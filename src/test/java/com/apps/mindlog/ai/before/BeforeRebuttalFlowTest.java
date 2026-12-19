package com.apps.mindlog.ai.before;

import com.apps.mindlog.after.AfterTestAdapters;
import com.apps.mindlog.ai.after.WorkerTestClient;
import com.apps.mindlog.ai.job.JobExecutor;
import com.apps.mindlog.ai.job.JobStatus;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"mindlog.security.master-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "mindlog.ai.max-requests-per-hour=20", "mindlog.ai.dispatch-enabled=false"})
@AutoConfigureMockMvc
@WithMockUser(username = "900")
@Import({AfterTestAdapters.class, WorkerTestClient.class})
class BeforeRebuttalFlowTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @Autowired JobExecutor executor;
    @Autowired WorkerTestClient.FakeClient client;

    @BeforeEach void setup() {
        cleanup(); client.reset();
        insertUser(900, "before-owner@example.com");
        insertUser(901, "before-other@example.com");
    }
    @AfterEach void cleanup() {
        jdbc.execute("DROP TRIGGER IF EXISTS reject_before_feedback_insert ON bf_ai_feedbacks");
        jdbc.execute("DROP FUNCTION IF EXISTS reject_before_feedback_insert()");
        jdbc.update("DELETE FROM users WHERE id IN (900,901)");
    }

    @Test void emptyHistoryIsDistinctAndFinalSaveStoresEmptyIds() throws Exception {
        client.answer = request -> new BeforeRebuttalResult("There may be another explanation, and I can take one small step.", false, null);
        var job = startRequest();
        executor.run(job);
        var poll = mvc.perform(get("/api/before-rebuttals/{id}", job).param("inputVersion", "1")
                        .header("X-API-Version", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.result.similarRecordsStatus").value("EMPTY"))
                .andExpect(jsonPath("$.result.similarRecords.length()").value(0)).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(poll).path("result").path("similarRecordsComment").isNull()).isTrue();
        var beforeId = save(job, null);
        assertThat(jdbc.queryForObject("SELECT similar_record_ids::text FROM bf_ai_feedbacks WHERE before_log_id=?",
                String.class, beforeId)).isEqualTo("[]");
    }

    @Test void onlyFiveMostRecentFinalizedOwnedRecordsAreReturnedAndStored() throws Exception {
        for (int i = 1; i <= 6; i++) insertFinalizedBefore(900 + i, 900, i);
        insertFinalizedBefore(920, 901, 99);
        client.answer = request -> {
            int count = json.readTree(request.inputJson()).path("similarRecords").size();
            return new BeforeRebuttalResult("두려움이 곧 사실을 뜻하지는 않아요. 한 가지 작은 행동부터 시도해 보세요.",
                    count > 0, count > 0 ? "지난 기록에서 예상과 다른 결과도 확인할 수 있어요." : null);
        };
        var job = startRequest(); executor.run(job);
        var response = mvc.perform(get("/api/before-rebuttals/{id}", job).param("inputVersion", "1")
                        .header("X-API-Version", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.result.similarRecordsStatus").value("AVAILABLE"))
                .andExpect(jsonPath("$.result.similarRecords.length()").value(5))
                .andReturn().getResponse().getContentAsString();
        var result = json.readTree(response).path("result").path("similarRecords");
        assertThat(java.util.stream.StreamSupport.stream(result.spliterator(), false)
                .map(record -> record.path("beforeLogId").asText()).toList()).doesNotContain("920");
        var beforeId = save(job, null);
        var savedIds = json.readTree(jdbc.queryForObject(
                "SELECT similar_record_ids::text FROM bf_ai_feedbacks WHERE before_log_id=?", String.class, beforeId));
        assertThat(savedIds.size()).isEqualTo(5);
        assertThat(savedIds.toString()).doesNotContain("920");
        mvc.perform(get("/api/before-logs/{id}", beforeId).header("X-API-Version", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rebuttal.similarRecords.length()").value(5))
                .andExpect(jsonPath("$.rebuttal.similarRecordsComment").isNotEmpty());
    }

    @Test void oneFinalizedHistoryGetsOneComment() throws Exception {
        insertFinalizedBefore(911, 900, 42);
        client.answer = request -> new BeforeRebuttalResult("두려움이 곧 사실을 뜻하지는 않아요.", true,
                "지난 기록에서는 예상과 다른 결과가 있었어요.");
        var job = startRequest(); executor.run(job);
        mvc.perform(get("/api/before-rebuttals/{id}", job).param("inputVersion", "1")
                        .header("X-API-Version", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.result.similarRecords.length()").value(1))
                .andExpect(jsonPath("$.result.similarRecordsComment").isNotEmpty());
    }

    @Test void changedInputVersionCannotPollOrSaveOldJob() throws Exception {
        var job = startRequest(); executor.run(job);
        mvc.perform(get("/api/before-rebuttals/{id}", job).param("inputVersion", "2")
                        .header("X-API-Version", "1"))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/before-logs").header("X-API-Version", "1")
                        .header("Idempotency-Key", UUID.randomUUID().toString()).contentType("application/json")
                        .content(createBody(job, 1, "입력이 바뀐 뒤 다른 원문")))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM before_logs WHERE user_id=900", Integer.class)).isZero();
    }

    @Test void failedWorkCanBePolledButCannotBeSaved() throws Exception {
        var job = startRequest(); executor.run(job);
        assertThat(jdbc.queryForObject("SELECT status FROM ai_jobs WHERE id=?", String.class, job)).isEqualTo("FAILED");
        mvc.perform(get("/api/before-rebuttals/{id}", job).param("inputVersion", "1")
                        .header("X-API-Version", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.failure").exists());
        mvc.perform(post("/api/before-logs").header("X-API-Version", "1")
                        .header("Idempotency-Key", UUID.randomUUID().toString()).contentType("application/json")
                        .content(createBody(job, 1, "걱정했던 일이 생길 것 같아요")))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM before_logs WHERE user_id=900", Integer.class)).isZero();
    }

    @Test void expiredResultCannotBeSaved() throws Exception {
        client.answer = request -> new BeforeRebuttalResult("두려움이 곧 사실을 뜻하지는 않아요.", false, null);
        var job = startRequest(); executor.run(job);
        jdbc.update("UPDATE ai_jobs SET expires_at=CURRENT_TIMESTAMP - INTERVAL '1 second' WHERE id=?", job);
        mvc.perform(post("/api/before-logs").header("X-API-Version", "1")
                        .header("Idempotency-Key", UUID.randomUUID().toString()).contentType("application/json")
                        .content(createBody(job, 1, "scenario")))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM before_logs WHERE user_id=900", Integer.class)).isZero();
    }

    @Test void sameIdempotencyKeyReplaysTheOriginalAcceptedJob() throws Exception {
        String key = UUID.randomUUID().toString();
        String body = "{\"situationTypeId\":1,\"expectedScore\":75,\"worstScenario\":\"scenario\",\"inputVersion\":1}";
        String first = mvc.perform(post("/api/before-rebuttals").header("X-API-Version", "1")
                        .header("Idempotency-Key", key).contentType("application/json").content(body))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        String replay = mvc.perform(post("/api/before-rebuttals").header("X-API-Version", "1")
                        .header("Idempotency-Key", key).contentType("application/json").content(body))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(replay).path("jobId").asString())
                .isEqualTo(json.readTree(first).path("jobId").asString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ai_jobs WHERE user_id=900", Integer.class)).isEqualTo(1);
    }

    @Test void failedFeedbackInsertRollsBackTheBeforeRow() throws Exception {
        client.answer = request -> new BeforeRebuttalResult("두려움이 곧 사실을 뜻하지는 않아요.", false, null);
        var job = startRequest(); executor.run(job);
        jdbc.execute("""
                CREATE FUNCTION reject_before_feedback_insert() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN RAISE EXCEPTION 'forced feedback insert failure'; END $$
                """);
        jdbc.execute("CREATE TRIGGER reject_before_feedback_insert BEFORE INSERT ON bf_ai_feedbacks " +
                "FOR EACH ROW EXECUTE FUNCTION reject_before_feedback_insert()");
        mvc.perform(post("/api/before-logs").header("X-API-Version", "1")
                        .header("Idempotency-Key", UUID.randomUUID().toString()).contentType("application/json")
                        .content(createBody(job, 1, "scenario")))
                .andExpect(status().isInternalServerError());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM before_logs WHERE user_id=900", Integer.class)).isZero();
    }

    private UUID startRequest() throws Exception {
        String body = "{\"situationTypeId\":1,\"expectedScore\":75,\"worstScenario\":\"scenario\",\"inputVersion\":1}";
        String response = mvc.perform(post("/api/before-rebuttals").header("X-API-Version", "1")
                        .header("Idempotency-Key", UUID.randomUUID().toString()).contentType("application/json").content(body))
                .andExpect(status().isAccepted()).andExpect(header().string("Retry-After", "2"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(response).path("jobId").asString());
    }

    private long save(UUID job, LocalDate scheduledAt) throws Exception {
        var result = mvc.perform(post("/api/before-logs").header("X-API-Version", "1")
                        .header("Idempotency-Key", UUID.randomUUID().toString()).contentType("application/json")
                        .content(createBody(job, 1, "scenario")))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(result).path("id").asLong();
    }
    private String createBody(UUID job, long version, String scenario) { return createBody(job, version, scenario, null); }
    private String createBody(UUID job, long version, String scenario, LocalDate scheduledAt) {
        var date = scheduledAt == null ? "" : "\"scheduledAt\":\"" + scheduledAt + "\",";
        return "{\"situationTypeId\":1," + date + "\"expectedScore\":75,\"worstScenario\":\""
                + scenario + "\",\"rebuttalJobId\":\"" + job + "\",\"inputVersion\":" + version + "}";
    }
    private void insertUser(long id, String email) {
        jdbc.update("""
                INSERT INTO users(id,email,nickname,gender,birth_year,representative_character_id,account_status,
                    onboarding_completed,after_reminder_enabled,weekly_report_start_day,created_at,updated_at)
                VALUES(?,?, 'test-user','female',2000,1,'active',true,true,'sun',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                """, id, email);
    }
    private void insertFinalizedBefore(long beforeId, long userId, int score) {
        jdbc.update("""
                INSERT INTO before_logs(id,user_id,situation_type_id,scheduled_at,expected_score,worst_scenario,created_at,updated_at)
                VALUES(?,?,1,?,70,'scenario',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                """, beforeId, userId, LocalDate.now(ZoneId.of("Asia/Seoul")).minusDays(score));
        jdbc.update("""
                INSERT INTO after_logs(before_log_id,actual_score,free_writing,final_diary,record_status,input_version,
                    finalized_at,created_at,updated_at)
                VALUES(?,?, 'writing','diary','FINALIZED',1,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                """, beforeId, score, java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(score * 60L)));
    }
}
