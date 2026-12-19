package com.apps.mindlog.ai.provider.gemini;

import static org.assertj.core.api.Assertions.*;

import com.apps.mindlog.ai.after.DiaryDraftResult;
import com.apps.mindlog.ai.common.InvalidLlmOutputException;
import com.apps.mindlog.ai.common.LlmClient;
import com.apps.mindlog.ai.common.LlmUnavailableException;
import com.apps.mindlog.ai.common.ValidatingLlmClient;
import com.apps.mindlog.ai.job.JobKind;
import com.sun.net.httpserver.HttpServer;

import jakarta.validation.Validation;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

class GeminiLlmTransportTest {
    private HttpServer server;
    private java.util.concurrent.ExecutorService workers;
    private final JsonMapper json = JsonMapper.builder().build();
    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicReference<JsonNode> received = new AtomicReference<>();
    private final AtomicReference<String> keyHeader = new AtomicReference<>();
    private final AtomicReference<URI> requestUri = new AtomicReference<>();
    private volatile int status = 200;
    private volatile String response;
    private volatile long headerDelay, bodyDelay;
    private volatile boolean chunked;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        workers = Executors.newVirtualThreadPerTaskExecutor();
        server.setExecutor(workers);
        response = success("{\"content\":\"테스트 일기\"}");
        server.createContext(
                "/",
                exchange -> {
                    try (exchange) {
                        calls.incrementAndGet();
                        keyHeader.set(exchange.getRequestHeaders().getFirst("x-goog-api-key"));
                        requestUri.set(exchange.getRequestURI());
                        received.set(json.readTree(exchange.getRequestBody().readAllBytes()));
                        pause(headerDelay);
                        byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
                        exchange.getResponseHeaders().add("Content-Type", "application/json");
                        if (status == 307)
                            exchange.getResponseHeaders().add("Location", "/redirected");
                        exchange.sendResponseHeaders(status, chunked ? 0 : bytes.length);
                        if (bodyDelay > 0) {
                            exchange.getResponseBody().write(bytes, 0, 1);
                            exchange.getResponseBody().flush();
                            pause(bodyDelay);
                            exchange.getResponseBody().write(bytes, 1, bytes.length - 1);
                        } else exchange.getResponseBody().write(bytes);
                    } catch (java.io.IOException closedAfterTimeout) {
                        /* Expected after cancellation. */
                    }
                });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
        workers.shutdownNow();
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private GeminiProperties properties() {
        var p = new GeminiProperties();
        p.setApiKey("test-secret");
        p.setModel("gemini-3.5-flash-lite");
        p.setBaseUrl(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v1beta/"));
        return p;
    }

    private LlmClient.Request<DiaryDraftResult> request(Duration timeout) {
        return new LlmClient.Request<>(
                JobKind.DIARY_DRAFT,
                "system instruction",
                "{\"writing\":\"private-input\"}",
                DiaryDraftResult.class,
                timeout);
    }

    private String success(String text) {
        return envelope("STOP", List.of(Map.of("text", text)));
    }

    private String envelope(String reason, List<Map<String, Object>> parts) {
        return json.writeValueAsString(
                Map.of(
                        "candidates",
                        List.of(
                                Map.of(
                                        "finishReason",
                                        reason,
                                        "content",
                                        Map.of("role", "model", "parts", parts)))));
    }

    @Test
    void sendsModelInPathKeyInHeaderAndSchemaWithSeparateSystemAndUserInput() {
        try (var transport = new GeminiLlmTransport(properties());
                var factory = Validation.buildDefaultValidatorFactory()) {
            var client =
                    new ValidatingLlmClient(
                            transport, factory.getValidator(), "gemini/gemini-3.5-flash-lite");
            assertThat(client.generate(request(Duration.ofSeconds(5))).content())
                    .isEqualTo("테스트 일기");
            assertThat(keyHeader.get()).isEqualTo("test-secret");
            assertThat(requestUri.get().getPath())
                    .isEqualTo("/v1beta/models/gemini-3.5-flash-lite:generateContent");
            assertThat(requestUri.get().getRawQuery()).isNull();
            var sent = received.get();
            assertThat(sent.at("/systemInstruction/parts/0/text").asText())
                    .isEqualTo("system instruction");
            assertThat(sent.at("/contents/0/role").asText()).isEqualTo("user");
            assertThat(sent.at("/contents/0/parts/0/text").asText()).contains("private-input");
            assertThat(sent.at("/generationConfig/responseMimeType").asText())
                    .isEqualTo("application/json");
            assertThat(sent.at("/generationConfig/candidateCount").intValue()).isEqualTo(1);
            assertThat(sent.at("/generationConfig/maxOutputTokens").intValue()).isEqualTo(4096);
            var schema = sent.at("/generationConfig/responseJsonSchema");
            assertThat(schema.path("type").asText()).isEqualTo("object");
            assertThat(schema.path("additionalProperties").booleanValue()).isFalse();
            assertThat(schema.path("properties").has("content")).isTrue();
            assertThat(sent.toString()).doesNotContain("test-secret");
            assertThat(properties().toString()).doesNotContain("test-secret");
        }
    }

    @Test
    void joinsTextPartsAndExcludesThoughts() {
        response =
                envelope(
                        "STOP",
                        List.of(
                                Map.of("thought", true, "text", "private reasoning"),
                                Map.of("text", "{\"content\":"),
                                Map.of("text", "\"테스트 일기\"}", "thoughtSignature", "ignored")));
        try (var transport = new GeminiLlmTransport(properties());
                var factory = Validation.buildDefaultValidatorFactory()) {
            var client = new ValidatingLlmClient(transport, factory.getValidator(), "gemini/test");
            assertThat(client.generate(request(Duration.ofSeconds(5))).content())
                    .isEqualTo("테스트 일기");
        }
    }

    @Test
    void httpFailuresDoNotLeakBodiesRetryOrFollowRedirects() {
        try (var transport = new GeminiLlmTransport(properties())) {
            for (int code : new int[] {307, 400, 401, 403, 429, 500, 503}) {
                status = code;
                response = "provider private body and test-secret";
                int before = calls.get();
                assertThatThrownBy(() -> transport.complete(request(Duration.ofSeconds(5))))
                        .isInstanceOf(LlmUnavailableException.class)
                        .hasMessage("AI provider unavailable")
                        .hasNoCause();
                assertThat(calls.get()).isEqualTo(before + 1);
            }
        }
    }

    @Test
    void deadlineBoundsHeadersAndBodyAndHonorsConfiguredShorterTimeout() {
        for (boolean stallBody : new boolean[] {false, true}) {
            headerDelay = stallBody ? 0 : 2000;
            bodyDelay = stallBody ? 2000 : 0;
            var p = properties();
            p.setTimeout(Duration.ofMillis(200));
            try (var transport = new GeminiLlmTransport(p)) {
                long started = System.nanoTime();
                assertThatThrownBy(() -> transport.complete(request(Duration.ofSeconds(5))))
                        .isInstanceOf(LlmUnavailableException.class);
                assertThat(Duration.ofNanos(System.nanoTime() - started))
                        .isLessThan(Duration.ofSeconds(1));
            }
        }
    }

    @Test
    void requestDeadlineCanBeShorterThanConfiguredTimeout() {
        headerDelay = 2000;
        try (var transport = new GeminiLlmTransport(properties())) {
            long started = System.nanoTime();
            assertThatThrownBy(() -> transport.complete(request(Duration.ofMillis(200))))
                    .isInstanceOf(LlmUnavailableException.class);
            assertThat(Duration.ofNanos(System.nanoTime() - started))
                    .isLessThan(Duration.ofSeconds(1));
        }
    }

    @Test
    void boundsFixedAndChunkedResponsesBeforeParsing() {
        var p = properties();
        p.setMaxResponseBytes(1024);
        try (var transport = new GeminiLlmTransport(p)) {
            for (boolean stream : new boolean[] {false, true}) {
                chunked = stream;
                response = success("가".repeat(2000));
                assertThatThrownBy(() -> transport.complete(request(Duration.ofSeconds(5))))
                        .isInstanceOf(LlmUnavailableException.class);
            }
        }
    }

    @Test
    void malformedEnvelopeOrIncompleteGenerationRemainRetryable() {
        try (var transport = new GeminiLlmTransport(properties())) {
            for (String malformed :
                    List.of(
                            "not JSON",
                            "[]",
                            "{}",
                            "{\"candidates\":[],\"candidates\":[]}",
                            success("{}") + "{}",
                            "{\"candidates\":[{},{}]}",
                            envelope("MAX_TOKENS", List.of(Map.of("text", "{\"content\":"))),
                            envelope("OTHER", List.of()),
                            envelope("MALFORMED_RESPONSE", List.of()),
                            envelope(
                                    "STOP",
                                    List.of(Map.of("functionCall", Map.of("name", "unexpected")))),
                            "{\"promptFeedback\":{\"blockReason\":\"OTHER\"}}")) {
                response = malformed;
                assertThatThrownBy(() -> transport.complete(request(Duration.ofSeconds(5))))
                        .isInstanceOf(LlmUnavailableException.class)
                        .hasNoCause();
            }
        }
    }

    @Test
    void explicitContentBlocksAndInvalidResultJsonAreInvalidOutput() {
        try (var transport = new GeminiLlmTransport(properties());
                var factory = Validation.buildDefaultValidatorFactory()) {
            var client = new ValidatingLlmClient(transport, factory.getValidator(), "gemini/test");
            for (String invalid :
                    List.of(
                            "{\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}",
                            envelope("SAFETY", List.of()),
                            envelope("RECITATION", List.of()),
                            success(""),
                            success("{\"content\":\" \"}"),
                            success("{\"content\":\"ok\",\"unexpected\":1}"),
                            success("{\"content\":\"a\",\"content\":\"b\"}"),
                            success("{\"content\":\"ok\"}{}"))) {
                response = invalid;
                assertThatThrownBy(() -> client.generate(request(Duration.ofSeconds(5))))
                        .isInstanceOf(InvalidLlmOutputException.class)
                        .hasNoCause();
            }
        }
    }

    @Test
    void validatesCredentialsModelPathAndEndpointWithoutExposingValues() {
        var p = properties();
        for (String model :
                List.of(
                        "",
                        "models/gemini-3.5-flash-lite",
                        "../other",
                        "model?key=secret",
                        "a\nb")) {
            p.setModel(model);
            assertThatIllegalArgumentException().isThrownBy(() -> new GeminiLlmTransport(p));
        }
        p.setModel("gemini-3.5-flash-lite");
        for (String key : List.of("", "test secret", "test-secret\nheader")) {
            p.setApiKey(key);
            assertThatIllegalArgumentException().isThrownBy(() -> new GeminiLlmTransport(p));
        }
        p.setApiKey("test-secret");
        for (String url :
                List.of(
                        "http://example.com/v1beta/",
                        "https://user:password@example.com/",
                        "https://example.com/?key=secret",
                        "https://example.com/#secret")) {
            p.setBaseUrl(URI.create(url));
            assertThatIllegalArgumentException().isThrownBy(() -> new GeminiLlmTransport(p));
        }
    }
}
