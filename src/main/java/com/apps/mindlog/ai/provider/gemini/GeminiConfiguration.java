package com.apps.mindlog.ai.provider.gemini;

import com.apps.mindlog.ai.common.LlmClient;
import com.apps.mindlog.ai.common.LlmTransport;
import com.apps.mindlog.ai.common.ValidatingLlmClient;

import jakarta.validation.Validator;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "mindlog.ai.provider", havingValue = "gemini")
@EnableConfigurationProperties(GeminiProperties.class)
public class GeminiConfiguration {
    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean(LlmTransport.class)
    GeminiLlmTransport geminiTransport(GeminiProperties properties) {
        return new GeminiLlmTransport(properties);
    }

    @Bean
    @ConditionalOnMissingBean(LlmClient.class)
    LlmClient llmClient(LlmTransport transport, Validator validator, GeminiProperties properties) {
        properties.validate();
        return new ValidatingLlmClient(transport, validator, "gemini/" + properties.getModel());
    }
}
