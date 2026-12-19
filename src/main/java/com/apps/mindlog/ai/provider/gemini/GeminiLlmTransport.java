package com.apps.mindlog.ai.provider.gemini;

import com.apps.mindlog.ai.common.InvalidLlmOutputException;
import com.apps.mindlog.ai.common.LlmClient;
import com.apps.mindlog.ai.common.LlmTransport;
import com.apps.mindlog.ai.common.LlmUnavailableException;
import com.apps.mindlog.ai.common.RecordJsonSchema;

import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

/** Google AI Studio API keys use the Gemini Developer API, not Vertex AI credentials. */
public final class GeminiLlmTransport implements LlmTransport, AutoCloseable {
    private static final Set<String> CONTENT_BLOCKS =
            Set.of(
                    "SAFETY",
                    "RECITATION",
                    "LANGUAGE",
                    "BLOCKLIST",
                    "PROHIBITED_CONTENT",
                    "SPII",
                    "IMAGE_SAFETY",
                    "IMAGE_PROHIBITED_CONTENT",
                    "IMAGE_RECITATION");
    private final HttpClient http;
    private final URI endpoint;
    private final String apiKey;
    private final Duration timeout;
    private final int maxOutputTokens;
    private final int maxResponseBytes;
    private final JsonMapper json =
            JsonMapper.builder()
                    .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .build();

    public GeminiLlmTransport(GeminiProperties properties) {
        properties.validate();
        apiKey = properties.getApiKey();
        timeout = properties.getTimeout();
        maxOutputTokens = properties.getMaxOutputTokens();
        maxResponseBytes = properties.getMaxResponseBytes();
        String base = properties.getBaseUrl().toString();
        endpoint =
                URI.create(
                        (base.endsWith("/") ? base : base + "/")
                                + "models/"
                                + properties.getModel()
                                + ":generateContent");
        http =
                HttpClient.newBuilder()
                        .connectTimeout(properties.getConnectTimeout())
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build();
    }

    @Override
    public String complete(LlmClient.Request<?> request) {
        Duration deadline = request.timeout().compareTo(timeout) < 0 ? request.timeout() : timeout;
        var activeResponse = new AtomicReference<ClientHttpResponse>();
        var task = new FutureTask<>(() -> exchange(request, deadline, activeResponse));
        Thread.ofVirtual().name("gemini-call").start(task);
        try {
            return task.get(deadline.toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new LlmUnavailableException();
        } catch (TimeoutException timedOut) {
            throw new LlmUnavailableException();
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof InvalidLlmOutputException)
                throw new InvalidLlmOutputException();
            throw new LlmUnavailableException();
        } finally {
            task.cancel(true);
            var response = activeResponse.getAndSet(null);
            if (response != null) response.close();
        }
    }

    private String exchange(
            LlmClient.Request<?> request,
            Duration deadline,
            AtomicReference<ClientHttpResponse> activeResponse) {
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(deadline);
        // Keep keys, prompts and provider errors out of global HTTP logging interceptors.
        var client = RestClient.builder().requestFactory(factory).build();
        var body =
                Map.of(
                        "systemInstruction",
                                Map.of("parts", List.of(Map.of("text", request.systemPrompt()))),
                        "contents",
                                List.of(
                                        Map.of(
                                                "role",
                                                "user",
                                                "parts",
                                                List.of(Map.of("text", request.inputJson())))),
                        "generationConfig",
                                Map.of(
                                        "candidateCount",
                                        1,
                                        "maxOutputTokens",
                                        maxOutputTokens,
                                        "responseMimeType",
                                        "application/json",
                                        "responseJsonSchema",
                                        RecordJsonSchema.forRecord(request.resultType())));
        return client.post()
                .uri(endpoint)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .header("x-goog-api-key", apiKey)
                .body(json.writeValueAsString(body))
                .exchange(
                        (httpRequest, response) -> {
                            activeResponse.set(response);
                            try {
                                if (Thread.currentThread().isInterrupted()
                                        || !response.getStatusCode().is2xxSuccessful())
                                    throw new LlmUnavailableException();
                                if (response.getHeaders().getContentLength() > maxResponseBytes)
                                    throw new LlmUnavailableException();
                                byte[] bytes = response.getBody().readNBytes(maxResponseBytes + 1);
                                if (bytes.length > maxResponseBytes)
                                    throw new LlmUnavailableException();
                                return extract(json.readTree(bytes));
                            } finally {
                                activeResponse.compareAndSet(response, null);
                            }
                        });
    }

    private String extract(JsonNode response) {
        if (response == null || !response.isObject()) throw new LlmUnavailableException();
        String block = response.path("promptFeedback").path("blockReason").asText("");
        if (CONTENT_BLOCKS.contains(block)) throw new InvalidLlmOutputException();
        if (!block.isEmpty() && !"BLOCK_REASON_UNSPECIFIED".equals(block))
            throw new LlmUnavailableException();
        var candidates = response.path("candidates");
        if (!candidates.isArray() || candidates.size() != 1) throw new LlmUnavailableException();
        var candidate = candidates.get(0);
        String reason = candidate.path("finishReason").asText();
        if (CONTENT_BLOCKS.contains(reason)) throw new InvalidLlmOutputException();
        if (!"STOP".equals(reason)) throw new LlmUnavailableException();
        var content = candidate.path("content");
        if (!"model".equals(content.path("role").asText()) || !content.path("parts").isArray())
            throw new LlmUnavailableException();
        var result = new StringBuilder();
        for (var part : content.path("parts")) {
            if (part.path("thought").asBoolean(false)) continue;
            if (!part.path("text").isString()) throw new LlmUnavailableException();
            result.append(part.path("text").asText());
        }
        if (result.toString().isBlank()) throw new InvalidLlmOutputException();
        return result.toString();
    }

    @Override
    public void close() {
        http.shutdownNow();
    }
}
