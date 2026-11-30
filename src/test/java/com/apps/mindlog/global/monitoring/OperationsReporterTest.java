package com.apps.mindlog.global.monitoring;

import static org.assertj.core.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.concurrent.*;
import java.util.zip.GZIPInputStream;

class OperationsReporterTest {
    @Test
    void sentryEnvelopeContainsOnlySafeOperationMetadata() throws Exception {
        var request = new CompletableFuture<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/api/1/envelope/",
                exchange -> {
                    try (var body = exchange.getRequestBody()) {
                        var stream =
                                "gzip"
                                                .equals(
                                                        exchange.getRequestHeaders()
                                                                .getFirst("Content-Encoding"))
                                        ? new GZIPInputStream(body)
                                        : body;
                        request.complete(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
                        exchange.sendResponseHeaders(200, 0);
                        exchange.close();
                    }
                });
        server.start();
        try (var reporter =
                new OperationsReporter(
                        "http://test@127.0.0.1:" + server.getAddress().getPort() + "/1")) {
            reporter.failure(94, "growth", LocalDate.of(2026, 11, 30), "BATCH_FAILED");
            String envelope = request.get(10, TimeUnit.SECONDS);
            assertThat(envelope)
                    .contains("BATCH_FAILED", "growth", "2026-11-30", "userId")
                    .doesNotContain(
                            "email",
                            "deviceToken",
                            "worstScenario",
                            "freeWriting",
                            "exception",
                            "stacktrace");
        } finally {
            server.stop(0);
        }
    }
}
