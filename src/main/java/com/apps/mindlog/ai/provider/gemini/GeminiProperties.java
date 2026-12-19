package com.apps.mindlog.ai.provider.gemini;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.time.Duration;
import java.util.Set;

@ConfigurationProperties("mindlog.ai.gemini")
public class GeminiProperties {
    private static final Set<String> LOOPBACK_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]");
    private String apiKey = "";
    private String model = "";
    private URI baseUrl = URI.create("https://generativelanguage.googleapis.com/v1beta/");
    private Duration timeout = Duration.ofSeconds(90);
    private Duration connectTimeout = Duration.ofSeconds(10);
    private int maxOutputTokens = 4096;
    private int maxResponseBytes = 1_000_000;

    public void validate() {
        if (apiKey == null || apiKey.isBlank() || apiKey.chars().anyMatch(c -> c <= 32 || c >= 127))
            throw new IllegalArgumentException(
                    "Gemini API key must be configured without whitespace");
        // The model is a single path segment, never a URL or a models/ resource path.
        if (model == null || !model.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}"))
            throw new IllegalArgumentException("Gemini model ID must be configured");
        if (baseUrl == null
                || baseUrl.getHost() == null
                || baseUrl.getUserInfo() != null
                || baseUrl.getQuery() != null
                || baseUrl.getFragment() != null
                || !("https".equals(baseUrl.getScheme())
                        || ("http".equals(baseUrl.getScheme())
                                && LOOPBACK_HOSTS.contains(baseUrl.getHost()))))
            throw new IllegalArgumentException(
                    "Gemini base URL must use HTTPS (HTTP is only allowed on loopback)");
        if (timeout == null
                || timeout.isNegative()
                || timeout.isZero()
                || timeout.compareTo(Duration.ofMinutes(10)) >= 0
                || connectTimeout == null
                || connectTimeout.isNegative()
                || connectTimeout.isZero())
            throw new IllegalArgumentException(
                    "LLM timeouts must be positive and the call must fit within the job lease");
        if (maxOutputTokens < 1
                || maxOutputTokens > 65_536
                || maxResponseBytes < 1024
                || maxResponseBytes > 1_000_000)
            throw new IllegalArgumentException("Invalid LLM response limit");
    }

    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String value) {
        apiKey = value;
    }

    public String getModel() {
        return model;
    }

    public void setModel(String value) {
        model = value;
    }

    public URI getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(URI value) {
        baseUrl = value;
    }

    public Duration getTimeout() {
        return timeout;
    }

    public void setTimeout(Duration value) {
        timeout = value;
    }

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration value) {
        connectTimeout = value;
    }

    public int getMaxOutputTokens() {
        return maxOutputTokens;
    }

    public void setMaxOutputTokens(int value) {
        maxOutputTokens = value;
    }

    public int getMaxResponseBytes() {
        return maxResponseBytes;
    }

    public void setMaxResponseBytes(int value) {
        maxResponseBytes = value;
    }

    @Override
    public String toString() {
        return "GeminiProperties[credentials redacted]";
    }
}
