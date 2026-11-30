package com.apps.mindlog.phase4;

import com.apps.mindlog.ai.common.LlmClient;
import com.apps.mindlog.auth.service.SignupSessionIssuer;
import com.apps.mindlog.global.security.AccessTokenCodec;
import com.apps.mindlog.notification.push.PushSender;
import com.apps.mindlog.report.ReportBatchService;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.*;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.time.*;
import java.util.List;

@SpringBootTest(
        properties = {
            "mindlog.security.master-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            "mindlog.ai.max-requests-per-hour=100",
            "mindlog.ai.dispatch-enabled=false",
            "mindlog.phase4.scheduling-enabled=true",
            "jobrunr.background-job-server.enabled=false"
        })
@AutoConfigureMockMvc
@Import(PhaseFourSupport.Config.class)
abstract class PhaseFourSupport {
    static final long USER = 94001, OTHER = 94002;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired AccessTokenCodec tokens;
    @Autowired SignupSessionIssuer sessions;
    @Autowired MutableClock clock;
    @Autowired FakeLlm llm;
    @Autowired FakePush push;
    @Autowired JsonMapper json;
    @Autowired PlatformTransactionManager transactions;
    long sequence;

    @BeforeEach
    void reset() {
        clock.set("2026-11-30T12:00:00Z");
        jdbc.update("DELETE FROM users WHERE id IN (?,?)", USER, OTHER);
        for (long id : List.of(USER, OTHER))
            jdbc.update(
                    """
INSERT INTO users(id,email,nickname,representative_character_id,gender,birth_year,account_status,
  onboarding_completed,after_reminder_enabled,weekly_report_start_day,created_at,updated_at)
VALUES(?,?,'테스트',1,'female',2000,'active',true,true,'mon',?,?)
""",
                    id,
                    id + "@phase4.test",
                    stamp("2026-10-01T00:00:00Z"),
                    stamp("2026-10-01T00:00:00Z"));
        sequence = 940000;
        llm.calls.clear();
        llm.fail = false;
        llm.beforeReturn = () -> {};
        push.tokens.clear();
        push.result = PushSender.Outcome.SENT;
        push.beforeReturn = () -> {};
    }

    long before(String created, String scheduled, int expected) {
        return before(USER, created, scheduled, expected, 1);
    }

    long before(long owner, String created, String scheduled, int expected, long situation) {
        long id = ++sequence;
        jdbc.update(
                """
INSERT INTO before_logs(id,user_id,situation_type_id,title,scheduled_at,expected_score,worst_scenario,created_at,updated_at)
VALUES(?,?,?,'기록',?,?,E'첫 줄\n두 번째 줄',?,?)
""",
                id,
                owner,
                situation,
                LocalDate.parse(scheduled),
                expected,
                stamp(created),
                stamp(created));
        return id;
    }

    void after(long before, String finalized, Integer score) {
        var at = finalized == null ? stamp("2026-11-28T00:00:00Z") : stamp(finalized);
        jdbc.update(
                """
INSERT INTO after_logs(id,before_log_id,actual_score,free_writing,record_status,input_version,finalized_at,final_diary,created_at,updated_at)
VALUES(?,?,?,'원문',?,1,?,?,?,?)
""",
                before,
                before,
                score,
                finalized == null ? "DRAFT" : "FINALIZED",
                finalized == null ? null : at,
                finalized == null ? null : "일기",
                at,
                at);
    }

    long device(long owner, String token) {
        var issued = sessions.issue(owner, token);
        return tokens.verify(issued.accessToken(), clock).sessionId();
    }

    HttpHeaders headers() {
        return headers(USER);
    }

    HttpHeaders headers(long id) {
        var result = new HttpHeaders();
        result.set("X-API-Version", "1");
        result.setBearerAuth(tokens.issue(id, clock.instant()));
        return result;
    }

    static Timestamp stamp(String value) {
        return Timestamp.from(Instant.parse(value));
    }

    void transaction(Runnable action) {
        new TransactionTemplate(transactions).executeWithoutResult(s -> action.run());
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Config {
        @Bean
        @ServiceConnection
        PostgreSQLContainer postgres() {
            return new PostgreSQLContainer("postgres:16-alpine");
        }

        @Bean
        @Primary
        MutableClock phaseFourClock() {
            return new MutableClock();
        }

        @Bean
        FakeLlm phaseFourLlm() {
            return new FakeLlm();
        }

        @Bean
        FakePush phaseFourPush() {
            return new FakePush();
        }
    }

    static class MutableClock extends Clock {
        private volatile Instant now = Instant.parse("2026-11-30T12:00:00Z");

        void set(String instant) {
            now = Instant.parse(instant);
        }

        void advance(long seconds) {
            now = now.plusSeconds(seconds);
        }

        public Instant instant() {
            return now;
        }

        public ZoneId getZone() {
            return ZoneId.of("Asia/Seoul");
        }

        public Clock withZone(ZoneId zone) {
            return new Clock() {
                public Instant instant() {
                    return now;
                }

                public ZoneId getZone() {
                    return zone;
                }

                public Clock withZone(ZoneId z) {
                    return MutableClock.this.withZone(z);
                }
            };
        }
    }

    static class FakeLlm implements LlmClient {
        final List<Request<?>> calls = new java.util.concurrent.CopyOnWriteArrayList<>();
        boolean fail;
        Runnable beforeReturn = () -> {};

        public String modelVersion() {
            return "test/model";
        }

        public <T> T generate(Request<T> request) {
            calls.add(request);
            beforeReturn.run();
            if (fail)
                throw new IllegalStateException(
                        "provider failed: confidential payload must never be logged");
            return request.resultType().cast(new ReportBatchService.Narrative("기록을 차근차근 돌아보아요."));
        }
    }

    static class FakePush implements PushSender {
        final List<String> tokens = new java.util.concurrent.CopyOnWriteArrayList<>();
        Outcome result = Outcome.SENT;
        Runnable beforeReturn = () -> {};

        public Outcome send(String token, long notification, long before) {
            tokens.add(token);
            beforeReturn.run();
            return result;
        }
    }
}
