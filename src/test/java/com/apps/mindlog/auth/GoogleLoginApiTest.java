package com.apps.mindlog.auth;

import com.apps.mindlog.auth.service.GoogleIdTokenVerifier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"mindlog.security.master-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", "mindlog.security.google-client-id=test-client"})
@AutoConfigureMockMvc
@Import({EmailLoginApiTest.Database.class})
class GoogleLoginApiTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean GoogleIdTokenVerifier verifier;

    @BeforeEach void clean() {
        jdbc.update("DELETE FROM refresh_sessions");
        jdbc.update("DELETE FROM device_tokens");
        jdbc.update("DELETE FROM social_accounts");
        jdbc.update("DELETE FROM users");
        jdbc.update("INSERT INTO emotion_characters(id,code,name,display_order,active,created_at,updated_at) VALUES(1,'anger','test',1,true,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP) ON CONFLICT(id) DO NOTHING");
    }

    @Test void createsGoogleAccountAndIssuesSessionThenReusesAccount() throws Exception {
        given(verifier.verify("valid")).willReturn(new GoogleIdTokenVerifier.Identity("google-sub", "new@example.com", "New User"));
        mvc.perform(login("valid"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.isNewUser").value(true))
                .andExpect(jsonPath("$.accessToken").isNotEmpty()).andExpect(jsonPath("$.refreshToken").isNotEmpty())
                .andExpect(jsonPath("$.expiresIn").value(3600));
        mvc.perform(login("valid"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.isNewUser").value(false));
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE lower(email)='new@example.com'", Integer.class)).isEqualTo(1);
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("SELECT count(*) FROM social_accounts WHERE provider_uid='google-sub'", Integer.class)).isEqualTo(1);
    }

    @Test void refusesToLinkExistingEmailAccount() throws Exception {
        jdbc.update("INSERT INTO users(email,nickname,representative_character_id,gender,birth_year,account_status,after_reminder_enabled,weekly_report_start_day,created_at,updated_at) VALUES('known@example.com','Known',1,'female',2000,'active',true,'sun',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        given(verifier.verify("valid")).willReturn(new GoogleIdTokenVerifier.Identity("another-sub", "known@example.com", "Known"));
        mvc.perform(login("valid")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("https://api.mindlog.com/problems/email-already-exists"));
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("SELECT count(*) FROM social_accounts", Integer.class)).isZero();
    }

    @Test void invalidTokenReturnsDocumentedProblem() throws Exception {
        given(verifier.verify("invalid")).willThrow(new com.apps.mindlog.global.error.exception.ApiException(
                com.apps.mindlog.global.error.ErrorType.INVALID_ID_TOKEN));
        mvc.perform(login("invalid")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.type").value("https://api.mindlog.com/problems/invalid-id-token"));
    }

    @Test void expiredTokenReturnsDocumentedProblem() throws Exception {
        given(verifier.verify("expired")).willThrow(new com.apps.mindlog.global.error.exception.ApiException(
                com.apps.mindlog.global.error.ErrorType.EXPIRED_ID_TOKEN));
        mvc.perform(login("expired")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.type").value("https://api.mindlog.com/problems/expired-id-token"));
    }

    @Test void newGoogleAccountMustAcceptRequiredAgreementsBeforeOnboardingCompletion() throws Exception {
        given(verifier.verify("valid")).willReturn(new GoogleIdTokenVerifier.Identity("google-sub", "new@example.com", "New User"));
        MvcResult result = mvc.perform(login("valid")).andExpect(status().isOk()).andReturn();
        String accessToken = com.jayway.jsonpath.JsonPath.read(result.getResponse().getContentAsString(), "$.accessToken");

        mvc.perform(profile(accessToken))
                .andExpect(status().isOk());
        mvc.perform(onboarding(accessToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("https://api.mindlog.com/problems/onboarding-required"));
    }

    @Test void recordsGoogleSignupAgreementHistory() throws Exception {
        given(verifier.verify("valid")).willReturn(new GoogleIdTokenVerifier.Identity("google-sub", "new@example.com", "New User"));
        MvcResult result = mvc.perform(login("valid")).andExpect(status().isOk()).andReturn();
        String accessToken = com.jayway.jsonpath.JsonPath.read(result.getResponse().getContentAsString(), "$.accessToken");

        for (String type : new String[] {"terms", "privacy", "sensitive"}) {
            mvc.perform(post("/api/users/me/agreements").header("X-API-Version", "1")
                            .header("Authorization", "Bearer " + accessToken).contentType("application/json")
                            .content("{\"agreementType\":\"" + type + "\",\"agreementVersion\":\"1.0\",\"agreed\":true}"))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.agreementType").value(type))
                    .andExpect(jsonPath("$.agreed").value(true));
        }
        mvc.perform(onboarding(accessToken)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("https://api.mindlog.com/problems/onboarding-required"));
        mvc.perform(profile(accessToken)).andExpect(status().isOk());
        mvc.perform(get("/api/home").header("X-API-Version", "1")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("https://api.mindlog.com/problems/onboarding-required"));
        org.assertj.core.api.Assertions.assertThat(mvc.perform(onboarding(accessToken)).andReturn()
                .getResponse().getStatus()).isIn(200, 400);
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM user_agreements WHERE user_id=(SELECT id FROM users WHERE email='new@example.com')",
                Integer.class)).isEqualTo(3);
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder login(String token) {
        return post("/api/auth/sessions").header("X-API-Version", "1").contentType("application/json")
                .content("{\"provider\":\"google\",\"idToken\":\"" + token + "\",\"deviceToken\":\"device-token\"}");
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder profile(String accessToken) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/users/me/profile")
                .header("X-API-Version", "1").header("Authorization", "Bearer " + accessToken)
                .contentType("application/json").content("{\"gender\":\"female\",\"birthYear\":2000}");
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder onboarding(String accessToken) {
        return put("/api/users/me/onboarding").header("X-API-Version", "1")
                .header("Authorization", "Bearer " + accessToken).contentType("application/json")
                .content("""
                        {"currentEmotionCode":"anger","baselineDiscomfortScore":50,
                         "situationTypeIds":[1],"bodySymptomIds":[1]}
                        """);
    }
}
