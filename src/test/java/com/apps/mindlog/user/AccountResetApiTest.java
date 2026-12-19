package com.apps.mindlog.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.apps.mindlog.ai.job.AsyncJob;
import com.apps.mindlog.ai.job.JobStore;
import com.apps.mindlog.auth.service.SignupSessionIssuer;
import com.apps.mindlog.global.security.AccountAccess;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest
@AutoConfigureMockMvc
@Import(AccountResetApiTest.Database.class)
@TestPropertySource(properties = "mindlog.security.master-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")
class AccountResetApiTest {
    private static final long USER_ID = 8501;

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired SignupSessionIssuer sessions;
    @Autowired JobStore jobs;
    @Autowired AccountAccess accounts;

    private SignupSessionIssuer.IssuedSession session;
    private long beforeId;
    private long notificationId;
    private UUID runningJobId;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM users WHERE id=?", USER_ID);
        jdbc.update("INSERT INTO users(id,email,password_hash,nickname,representative_character_id,current_emotion_code,gender,birth_year,"
                + "onboarding_completed,data_generation,account_status,baseline_discomfort_score,after_reminder_enabled,"
                + "weekly_report_start_day,created_at,updated_at) VALUES(?,?,?,?,1,'anger','female',1998,true,0,'active',42,true,'mon',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                USER_ID, "reset-" + USER_ID + "@example.com", new BCryptPasswordEncoder().encode("Reset123!"), "Reset User");
        jdbc.update("INSERT INTO social_accounts(user_id,provider,provider_uid,connected_at) VALUES(?,'google',?,CURRENT_TIMESTAMP)",
                USER_ID, "google-reset-" + USER_ID);
        jdbc.update("INSERT INTO user_agreements(user_id,agreement_type,agreement_version,agreed,agreed_at) "
                + "VALUES(?,'terms','v1',true,CURRENT_TIMESTAMP)", USER_ID);
        jdbc.update("INSERT INTO user_onboarding_situations(user_id,situation_type_id,created_at) VALUES(?,1,CURRENT_TIMESTAMP)", USER_ID);
        jdbc.update("INSERT INTO user_onboarding_symptoms(user_id,body_symptom_id,created_at) VALUES(?,1,CURRENT_TIMESTAMP)", USER_ID);
        jdbc.update("""
                INSERT INTO idempotency_records(user_id,data_generation,operation,request_key,request_hash,
                    response_status,response_body,response_headers,created_at)
                VALUES(?,0,'before-log-create','old-record-response',decode('00','hex'),201,
                    '{"worstScenario":"deleted record content"}','{}'::jsonb,CURRENT_TIMESTAMP)
                """, USER_ID);

        session = sessions.issue(USER_ID, "reset-device-token-" + USER_ID);
        beforeId = jdbc.queryForObject("""
                INSERT INTO before_logs(user_id,situation_type_id,scheduled_at,expected_score,worst_scenario,created_at,updated_at)
                VALUES(?,1,CURRENT_DATE,80,'worst case',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP) RETURNING id
                """, Long.class, USER_ID);
        long afterId = jdbc.queryForObject("""
                INSERT INTO after_logs(before_log_id,free_writing,record_status,input_version,created_at,updated_at)
                VALUES(?,'reflection','DRAFT',1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP) RETURNING id
                """, Long.class, beforeId);
        jdbc.update("INSERT INTO bf_ai_feedbacks(before_log_id,feedback_content,model_version,created_at,updated_at) "
                + "VALUES(?,'before insight','test',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", beforeId);
        jdbc.update("INSERT INTO af_ai_feedbacks(after_log_id,analysis_status,input_version,created_at,updated_at) "
                + "VALUES(?,'COMPLETED',1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", afterId);
        long insightId = jdbc.queryForObject("""
                INSERT INTO ai_insights(after_log_id,insight_type,display_order,insight_content,created_at,updated_at)
                VALUES(?,'reflection_question',1,'insight',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP) RETURNING id
                """, Long.class, afterId);
        jdbc.update("INSERT INTO after_factor_judgements(after_log_id,ai_insight_id,answer,created_at,updated_at) "
                + "VALUES(?,?,true,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", afterId, insightId);
        jdbc.update("INSERT INTO after_analysis_cards(after_log_id,input_version,tag_label,title,content,display_order,created_at) "
                + "VALUES(?,1,'resilience','card','content',1,CURRENT_TIMESTAMP)", afterId);

        notificationId = jdbc.queryForObject("""
                INSERT INTO notifications(user_id,type,priority,before_log_id,scheduled_at,dedup_key,status,created_at,updated_at)
                VALUES(?,'after_induce',1,?,CURRENT_TIMESTAMP,'after-reset','pending',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP) RETURNING id
                """, Long.class, USER_ID, beforeId);
        jdbc.update("INSERT INTO notification_deliveries(notification_id,device_token_id,channel,status,created_at,updated_at,"
                + "delivery_date,recipient_user_id,data_generation) "
                + "SELECT ?,id,'push','pending',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,CURRENT_DATE,?,0 FROM device_tokens WHERE user_id=?",
                notificationId, USER_ID, USER_ID);
        jdbc.update("INSERT INTO user_notification_states(user_id,suppressed_until,updated_at) "
                + "VALUES(?,CURRENT_TIMESTAMP + INTERVAL '10 minutes',CURRENT_TIMESTAMP)", USER_ID);
        jdbc.update("INSERT INTO user_insights(user_id,insight_type,period_start,period_end,content,model_version,computed_at,created_at,updated_at) "
                + "VALUES(?,'distortion_stats',CURRENT_DATE,CURRENT_DATE,'{}'::jsonb,'test',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", USER_ID);
        jdbc.update("INSERT INTO report_batch_runs(user_id,data_generation,kind,run_date,status,snapshot,started_at,completed_at) "
                + "VALUES(?,0,'distortion_stats',CURRENT_DATE,'completed','{}'::jsonb,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", USER_ID);

        runningJobId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO ai_jobs(id,user_id,after_log_id,kind,status,request_key,input_version,data_generation,input_snapshot,
                    result,retryable,created_at,updated_at,attempt_token,lease_until)
                VALUES(?,?,?,'after_analysis','PROCESSING',?,1,0,'{}'::jsonb,'{}'::jsonb,false,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,?,CURRENT_TIMESTAMP + INTERVAL '10 minutes')
                """, runningJobId, USER_ID, afterId, UUID.randomUUID(), UUID.randomUUID());
    }

    @Test
    void deletesRecordAiNotificationAndReportDataButKeepsAccountAndSession() throws Exception {
        AsyncJob inFlight = jobs.find(runningJobId).orElseThrow();

        var response = mvc.perform(reset("account-reset-" + USER_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resetAt").isNotEmpty())
                .andReturn();
        String resetAt = com.jayway.jsonpath.JsonPath.read(response.getResponse().getContentAsString(), "$.resetAt");

        assertThat(jdbc.queryForObject("SELECT count(*) FROM before_logs WHERE user_id=?", Integer.class, USER_ID)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM after_logs WHERE before_log_id=?", Integer.class, beforeId)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bf_ai_feedbacks WHERE before_log_id=?", Integer.class, beforeId)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM af_ai_feedbacks WHERE after_log_id=?", Integer.class, inFlight.afterLogId())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ai_insights WHERE after_log_id=?", Integer.class, inFlight.afterLogId())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM after_factor_judgements WHERE after_log_id=?", Integer.class, inFlight.afterLogId())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM after_analysis_cards WHERE after_log_id=?", Integer.class, inFlight.afterLogId())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE user_id=?", Integer.class, USER_ID)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_deliveries WHERE notification_id=?", Integer.class, notificationId)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_notification_states WHERE user_id=?", Integer.class, USER_ID)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_insights WHERE user_id=?", Integer.class, USER_ID)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM report_batch_runs WHERE user_id=?", Integer.class, USER_ID)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ai_jobs WHERE user_id=?", Integer.class, USER_ID)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM idempotency_records WHERE user_id=? AND operation='before-log-create'",
                Integer.class, USER_ID)).isZero();
        assertThat(jdbc.queryForObject("SELECT data_generation FROM users WHERE id=?", Long.class, USER_ID)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE id=? AND nickname='Reset User' AND baseline_discomfort_score=42 "
                + "AND after_reminder_enabled AND weekly_report_start_day='mon' AND current_emotion_code='anger'", Integer.class, USER_ID)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM social_accounts WHERE user_id=?", Integer.class, USER_ID)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_agreements WHERE user_id=?", Integer.class, USER_ID)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_onboarding_situations WHERE user_id=?", Integer.class, USER_ID)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_onboarding_symptoms WHERE user_id=?", Integer.class, USER_ID)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM device_tokens WHERE user_id=?", Integer.class, USER_ID)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_sessions WHERE user_id=? AND revoked_at IS NULL", Integer.class, USER_ID)).isEqualTo(1);

        boolean applied = jobs.complete(inFlight, "{}", job -> accounts.lock(job.userId())
                .filter(account -> account.dataGeneration() == job.dataGeneration()).isPresent(),
                () -> jdbc.update("INSERT INTO before_logs(user_id,situation_type_id,scheduled_at,expected_score,worst_scenario,created_at,updated_at) "
                        + "VALUES(?,1,CURRENT_DATE,80,'late result',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", USER_ID));
        assertThat(applied).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM before_logs WHERE user_id=?", Integer.class, USER_ID)).isZero();

        mvc.perform(reset("account-reset-" + USER_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resetAt").value(resetAt));
        assertThat(jdbc.queryForObject("SELECT data_generation FROM users WHERE id=?", Long.class, USER_ID)).isEqualTo(1L);
    }

    @Test
    void replaysBodylessResetAndRequiresAuthenticationAndKey() throws Exception {
        var first = mvc.perform(reset("reset-replay-" + USER_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resetAt").isNotEmpty())
                .andReturn();
        var replay = mvc.perform(reset("reset-replay-" + USER_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resetAt").isNotEmpty())
                .andReturn();
        assertThat(replay.getResponse().getContentAsString()).isEqualTo(first.getResponse().getContentAsString());
        assertThat(jdbc.queryForObject("SELECT data_generation FROM users WHERE id=?", Long.class, USER_ID)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM before_logs WHERE user_id=?", Integer.class, USER_ID)).isZero();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/users/me")
                        .header("X-API-Version", "1").header("Authorization", "Bearer " + session.accessToken()))
                .andExpect(status().isOk());

        mvc.perform(post("/api/users/me/reset").header("X-API-Version", "1"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/users/me/reset").header("X-API-Version", "1")
                        .header("Authorization", "Bearer " + session.accessToken()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://api.mindlog.com/problems/validation-error"));
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder reset(String key) {
        return post("/api/users/me/reset").header("X-API-Version", "1")
                .header("Authorization", "Bearer " + session.accessToken()).header("Idempotency-Key", key);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Database {
        @Bean @ServiceConnection PostgreSQLContainer postgres() {
            return new PostgreSQLContainer("postgres:16-alpine");
        }
    }
}
