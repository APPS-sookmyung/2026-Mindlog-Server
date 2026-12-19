package com.apps.mindlog.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.apps.mindlog.auth.service.SignupSessionIssuer;
import com.apps.mindlog.global.security.AccessTokenCodec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@Import(EmailLoginApiTest.Database.class)
@TestPropertySource(properties = "mindlog.security.master-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")
class PasswordChangeApiTest {
    private static final BCryptPasswordEncoder PASSWORDS = new BCryptPasswordEncoder();
    private static final String CURRENT_PASSWORD = "Current123!";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired SignupSessionIssuer sessions;
    @Autowired AccessTokenCodec tokens;
    private long userId;
    private SignupSessionIssuer.IssuedSession currentSession;
    private SignupSessionIssuer.IssuedSession otherSession;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM refresh_sessions");
        jdbc.update("DELETE FROM device_tokens");
        jdbc.update("DELETE FROM users");
        jdbc.update("INSERT INTO emotion_characters(id,code,name,display_order,active,created_at,updated_at) "
                + "VALUES(1,'anger','test',1,true,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP) ON CONFLICT(id) DO NOTHING");
        jdbc.update("""
                INSERT INTO users(email,password_hash,nickname,representative_character_id,gender,birth_year,
                    onboarding_completed,account_status,after_reminder_enabled,weekly_report_start_day,created_at,updated_at)
                VALUES('password@example.com',?,'Password User',1,'female',2000,true,'active',true,'sun',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                """, PASSWORDS.encode(CURRENT_PASSWORD));
        userId = jdbc.queryForObject("SELECT id FROM users WHERE email='password@example.com'", Long.class);
        currentSession = sessions.issue(userId, "current-device");
        otherSession = sessions.issue(userId, "other-device");
    }

    @Test
    void changesPasswordKeepsCurrentSessionAndImmediatelyRevokesOtherSessions() throws Exception {
        mvc.perform(change(currentSession.accessToken(), "password-change-1", CURRENT_PASSWORD, "NewPassword456!", "NewPassword456!"))
                .andExpect(status().isNoContent());

        String passwordHash = jdbc.queryForObject("SELECT password_hash FROM users WHERE id=?", String.class, userId);
        assertThat(PASSWORDS.matches("NewPassword456!", passwordHash)).isTrue();
        assertThat(PASSWORDS.matches(CURRENT_PASSWORD, passwordHash)).isFalse();
        assertThat(jdbc.queryForObject("SELECT password_changed_at IS NOT NULL FROM users WHERE id=?", Boolean.class, userId)).isTrue();
        assertThat(jdbc.queryForObject("SELECT revoked_at IS NULL FROM refresh_sessions WHERE refresh_token_hash=?",
                Boolean.class, tokens.refreshTokenHash(currentSession.refreshToken()))).isTrue();
        assertThat(jdbc.queryForObject("SELECT revoked_at IS NOT NULL FROM refresh_sessions WHERE refresh_token_hash=?",
                Boolean.class, tokens.refreshTokenHash(otherSession.refreshToken()))).isTrue();

        mvc.perform(get("/api/users/me").header("X-API-Version", "1")
                        .header("Authorization", "Bearer " + currentSession.accessToken()))
                .andExpect(status().isOk());
        mvc.perform(get("/api/users/me").header("X-API-Version", "1")
                        .header("Authorization", "Bearer " + otherSession.accessToken()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.type").value("https://api.mindlog.com/problems/invalid-token"));
        mvc.perform(refresh(otherSession.refreshToken()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.type").value("https://api.mindlog.com/problems/invalid-refresh-token"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM device_tokens WHERE user_id=?", Integer.class, userId)).isEqualTo(1);

        mvc.perform(emailLogin(CURRENT_PASSWORD))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.type").value("https://api.mindlog.com/problems/invalid-credentials"));
        mvc.perform(emailLogin("NewPassword456!"))
                .andExpect(status().isOk());
    }

    @Test
    void replaysSuccessfulRequestAndRejectsDifferentBodyForSameKey() throws Exception {
        mvc.perform(change(currentSession.accessToken(), "password-replay-1", CURRENT_PASSWORD,
                        "NewPassword456!", "NewPassword456!"))
                .andExpect(status().isNoContent());
        mvc.perform(change(currentSession.accessToken(), "password-replay-1", CURRENT_PASSWORD,
                        "NewPassword456!", "NewPassword456!"))
                .andExpect(status().isNoContent());
        mvc.perform(change(currentSession.accessToken(), "password-replay-1", "NewPassword456!",
                        "AnotherPassword789!", "AnotherPassword789!"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("https://api.mindlog.com/problems/idempotency-conflict"));
    }

    @Test
    void wrongCurrentPasswordDoesNotChangePasswordOrRevokeSessions() throws Exception {
        mvc.perform(change(currentSession.accessToken(), "password-wrong-current", "WrongPassword123!",
                        "NewPassword456!", "NewPassword456!"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://api.mindlog.com/problems/current-password-mismatch"));
        assertThat(PASSWORDS.matches(CURRENT_PASSWORD,
                jdbc.queryForObject("SELECT password_hash FROM users WHERE id=?", String.class, userId))).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_sessions WHERE user_id=? AND revoked_at IS NULL",
                Integer.class, userId)).isEqualTo(2);
    }

    @Test
    void rejectsGoogleOnlyAccountWithDocumentedConflict() throws Exception {
        jdbc.update("UPDATE users SET password_hash=NULL WHERE id=?", userId);
        jdbc.update("INSERT INTO social_accounts(user_id,provider,provider_uid,connected_at) VALUES(?,'google','google-sub',CURRENT_TIMESTAMP)", userId);

        mvc.perform(change(currentSession.accessToken(), "password-google-only", CURRENT_PASSWORD,
                        "NewPassword456!", "NewPassword456!"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("https://api.mindlog.com/problems/social-account-only"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_sessions WHERE user_id=? AND revoked_at IS NULL",
                Integer.class, userId)).isEqualTo(2);
    }

    @Test
    void validatesNewPasswordConfirmationAndDifferentValue() throws Exception {
        mvc.perform(change(currentSession.accessToken(), "password-confirm-mismatch", CURRENT_PASSWORD,
                        "NewPassword456!", "OtherPassword789!"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://api.mindlog.com/problems/validation-error"));
        mvc.perform(change(currentSession.accessToken(), "password-same", CURRENT_PASSWORD,
                        CURRENT_PASSWORD, CURRENT_PASSWORD))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://api.mindlog.com/problems/validation-error"));
        mvc.perform(change(currentSession.accessToken(), "password-invalid-format", CURRENT_PASSWORD,
                        "invalid-password", "invalid-password"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://api.mindlog.com/problems/validation-error"));
    }

    @Test
    void requiresAuthenticationAndIdempotencyKey() throws Exception {
        mvc.perform(put("/api/users/me/password").header("X-API-Version", "1").contentType("application/json")
                        .content(passwordBody(CURRENT_PASSWORD, "NewPassword456!", "NewPassword456!")))
                .andExpect(status().isUnauthorized());
        mvc.perform(put("/api/users/me/password").header("X-API-Version", "1")
                        .header("Authorization", "Bearer " + currentSession.accessToken()).contentType("application/json")
                        .content(passwordBody(CURRENT_PASSWORD, "NewPassword456!", "NewPassword456!")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://api.mindlog.com/problems/validation-error"));
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder change(String accessToken,
            String key, String currentPassword, String newPassword, String confirmation) {
        return put("/api/users/me/password").header("X-API-Version", "1")
                .header("Authorization", "Bearer " + accessToken).header("Idempotency-Key", key)
                .contentType("application/json").content(passwordBody(currentPassword, newPassword, confirmation));
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder refresh(String token) {
        return post("/api/auth/sessions/refresh").header("X-API-Version", "1").contentType("application/json")
                .content("{\"refreshToken\":\"" + token + "\"}");
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder emailLogin(String password) {
        return post("/api/auth/email-sessions").header("X-API-Version", "1").contentType("application/json")
                .content("{\"email\":\"password@example.com\",\"password\":\"" + password + "\"}");
    }

    private static String passwordBody(String currentPassword, String newPassword, String confirmation) {
        return "{\"currentPassword\":\"" + currentPassword + "\",\"newPassword\":\"" + newPassword
                + "\",\"newPasswordConfirm\":\"" + confirmation + "\"}";
    }

}
