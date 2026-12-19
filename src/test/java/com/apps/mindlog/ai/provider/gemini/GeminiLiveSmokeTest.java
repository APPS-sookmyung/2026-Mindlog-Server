package com.apps.mindlog.ai.provider.gemini;

import static org.assertj.core.api.Assertions.*;

import com.apps.mindlog.ai.common.LlmClient;
import com.apps.mindlog.ai.job.JobKind;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.constraints.NotBlank;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Duration;

/** One synthetic API request, without a database. Explicit opt-in may incur API charges. */
@EnabledIfEnvironmentVariable(named = "MINDLOG_LIVE_GEMINI_TEST", matches = "true")
class GeminiLiveSmokeTest {
    record SmokeResult(@NotBlank String status) {}

    @Test
    void selectedModelReturnsOneValidatedJsonObject() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            new ApplicationContextRunner()
                    .withInitializer(new ConfigDataApplicationContextInitializer())
                    .withUserConfiguration(GeminiConfiguration.class)
                    .withBean(Validator.class, factory::getValidator)
                    .withPropertyValues(
                            "mindlog.ai.provider=gemini",
                            "mindlog.ai.gemini.max-output-tokens=1024")
                    .run(
                            app -> {
                                assertThat(app).hasNotFailed();
                                var result =
                                        app.getBean(LlmClient.class)
                                                .generate(
                                                        new LlmClient.Request<>(
                                                                JobKind.DIARY_DRAFT,
                                                                "Return JSON with status equal to"
                                                                    + " OK. This is a synthetic"
                                                                    + " connection test.",
                                                                "{\"test\":\"connection\"}",
                                                                SmokeResult.class,
                                                                Duration.ofSeconds(30)));
                                assertThat(result.status()).isEqualTo("OK");
                            });
        }
    }
}
