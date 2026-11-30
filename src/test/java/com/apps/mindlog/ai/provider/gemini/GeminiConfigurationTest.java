package com.apps.mindlog.ai.provider.gemini;

import static org.assertj.core.api.Assertions.*;

import com.apps.mindlog.ai.common.LlmClient;
import com.apps.mindlog.ai.common.LlmTransport;
import com.apps.mindlog.ai.provider.openai.OpenAiConfiguration;
import com.apps.mindlog.ai.provider.openai.OpenAiLlmTransport;

import jakarta.validation.Validation;
import jakarta.validation.Validator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.nio.file.Files;
import java.nio.file.Path;

class GeminiConfigurationTest {
    private ApplicationContextRunner runner(Validator validator) {
        return new ApplicationContextRunner()
                .withUserConfiguration(GeminiConfiguration.class, OpenAiConfiguration.class)
                .withBean(Validator.class, () -> validator);
    }

    @Test
    void providerIsOptInAndMissingCredentialsFailBeforeServingRequests() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var runner = runner(factory.getValidator());
            runner.run(
                    app ->
                            assertThat(app)
                                    .doesNotHaveBean(LlmClient.class)
                                    .doesNotHaveBean(LlmTransport.class));
            runner.withPropertyValues("mindlog.ai.provider=gemini")
                    .run(app -> assertThat(app).hasFailed());
            runner.withPropertyValues(
                            "mindlog.ai.provider=gemini", "mindlog.ai.gemini.api-key=test-key")
                    .run(app -> assertThat(app).hasFailed());
        }
    }

    @Test
    void providerSelectionRegistersExactlyOneClientAndKeepsOpenAiAvailable() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var runner =
                    runner(factory.getValidator())
                            .withPropertyValues(
                                    "mindlog.ai.gemini.api-key=test-key",
                                    "mindlog.ai.gemini.model=gemini-3.5-flash-lite",
                                    "mindlog.ai.openai.api-key=test-key",
                                    "mindlog.ai.openai.model=other-model");
            runner.withPropertyValues("mindlog.ai.provider=gemini")
                    .run(
                            app -> {
                                assertThat(app)
                                        .hasSingleBean(LlmClient.class)
                                        .hasSingleBean(LlmTransport.class)
                                        .hasSingleBean(GeminiLlmTransport.class)
                                        .doesNotHaveBean(OpenAiLlmTransport.class);
                                assertThat(app.getBean(LlmClient.class).modelVersion())
                                        .isEqualTo("gemini/gemini-3.5-flash-lite");
                            });
            runner.withPropertyValues("mindlog.ai.provider=openai")
                    .run(
                            app -> {
                                assertThat(app)
                                        .hasSingleBean(OpenAiLlmTransport.class)
                                        .doesNotHaveBean(GeminiLlmTransport.class);
                                assertThat(app.getBean(LlmClient.class).modelVersion())
                                        .isEqualTo("openai/other-model");
                            });
        }
    }

    @Test
    void propertiesFormatEnvFileResolvesApplicationPlaceholders(@TempDir Path directory)
            throws Exception {
        var envFile = directory.resolve(".env");
        Files.writeString(
                envFile, "GEMINI_API_KEY=file-test-key\nLLM_MODEL=gemini-3.5-flash-lite\n");
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            runner(factory.getValidator())
                    .withInitializer(new ConfigDataApplicationContextInitializer())
                    .withPropertyValues(
                            "spring.config.import=optional:" + envFile.toUri() + "[.properties]",
                            "LLM_PROVIDER=gemini")
                    .run(
                            app -> {
                                assertThat(app).hasSingleBean(GeminiLlmTransport.class);
                                var properties = app.getBean(GeminiProperties.class);
                                assertThat(properties.getApiKey()).isEqualTo("file-test-key");
                                assertThat(properties.getModel())
                                        .isEqualTo("gemini-3.5-flash-lite");
                            });
        }
    }
}
