package com.apps.mindlog.phase4;

import static org.assertj.core.api.Assertions.*;

import com.apps.mindlog.report.PhaseFourJobs;
import com.apps.mindlog.report.ReportBatchService;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDate;

class ReportBatchTest extends PhaseFourSupport {
    @Autowired ReportBatchService batches;
    @Autowired PhaseFourJobs jobs;
    static final LocalDate RUN = LocalDate.of(2026, 11, 30);

    long completed(String finalized, int expected, int actual) {
        long b = before("2026-10-01T00:00:00Z", "2026-10-01", expected);
        after(b, finalized, actual);
        return b;
    }

    void tag(long record, long tag) {
        jdbc.update(
                "INSERT INTO"
                    + " after_distortions(after_log_id,distortion_tag_id,evidence,explanation,created_at)"
                    + " VALUES(?,?,'근거','설명',?)",
                record,
                tag,
                stamp("2026-11-01T00:00:00Z"));
    }

    @Test
    void cumulativeStatisticsUseAllCompletedRecordsThroughYesterdayAndCountOneTagPerRecord() {
        long old = completed("2026-10-01T00:00:00Z", 80, 40);
        long recent = completed("2026-11-29T14:59:59Z", 60, 20);
        long today = completed("2026-11-29T15:00:00Z", 100, 100);
        long draft = before("2026-11-01T00:00:00Z", "2026-11-01", 100);
        after(draft, null, null);
        long foreign = before(OTHER, "2026-11-01T00:00:00Z", "2026-11-01", 100, 1);
        after(foreign, "2026-11-02T00:00:00Z", 100);
        var tags =
                jdbc.queryForList(
                        "SELECT id FROM distortion_tags WHERE active ORDER BY display_order LIMIT"
                            + " 2",
                        Long.class);
        tag(old, tags.get(0));
        tag(old, tags.get(0));
        tag(recent, tags.get(1));
        tag(today, tags.get(0));
        tag(draft, tags.get(0));
        tag(foreign, tags.get(0));
        batches.runForUser(USER, RUN);
        var distortions = batches.latest(USER, "distortion_stats");
        assertThat(distortions.periodStart()).isNull();
        assertThat(distortions.periodEnd()).isEqualTo(RUN.minusDays(1));
        assertThat(distortions.content().get("totalCount").asInt()).isEqualTo(2);
        assertThat(distortions.content().get("recordCount").asInt()).isEqualTo(2);
        assertThat(distortions.content().get("tags").get(0).get("distortionTagId").asLong())
                .isEqualTo(tags.get(0));
        var situation = batches.latest(USER, "situation_comparison");
        assertThat(situation.periodStart()).isEqualTo(LocalDate.of(2026, 10, 1));
        assertThat(situation.content().get(0).get("recordCount").asInt()).isEqualTo(2);
        assertThat(situation.content().get(0).get("averageExpectedScore").asDouble()).isEqualTo(70);
        assertThat(situation.content().get(0).get("averageActualScore").asDouble()).isEqualTo(30);
        assertThat(llm.calls)
                .allSatisfy(
                        call ->
                                assertThat(call.inputJson())
                                        .doesNotContain("첫 줄", "원문", "@phase4.test"));
    }

    @Test
    void completedEmptyIsDifferentFromNeverComputedAndDoesNotCallAi() {
        assertThat(batches.latest(USER, "distortion_stats").computedAt()).isNull();
        batches.runForUser(USER, RUN);
        assertThat(batches.latest(USER, "distortion_stats").content().get("tags").isEmpty())
                .isTrue();
        assertThat(batches.latest(USER, "distortion_stats").content().get("message").isNull())
                .isTrue();
        assertThat(batches.latest(USER, "situation_comparison").computedAt()).isNotNull();
        assertThat(batches.latest(USER, "situation_comparison").content().isEmpty()).isTrue();
        assertThat(batches.latest(USER, "growth").content().get("message").asString())
                .isEqualTo("비교할 기록이 부족해요");
        assertThat(llm.calls).isEmpty();
    }

    @Test
    void repeatedAndConcurrentInvocationsReserveEachDailyKindOnce() throws Exception {
        completed("2026-10-20T00:00:00Z", 80, 80);
        completed("2026-11-29T00:00:00Z", 60, 40);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new java.util.concurrent.CountDownLatch(1);
            var one =
                    executor.submit(
                            () -> {
                                start.await();
                                batches.runForUser(USER, RUN);
                                return 0;
                            });
            var two =
                    executor.submit(
                            () -> {
                                start.await();
                                batches.runForUser(USER, RUN);
                                return 0;
                            });
            start.countDown();
            one.get(15, java.util.concurrent.TimeUnit.SECONDS);
            two.get(15, java.util.concurrent.TimeUnit.SECONDS);
        }
        batches.runForUser(USER, RUN);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM report_batch_runs WHERE user_id=?",
                                Integer.class,
                                USER))
                .isEqualTo(3);
        assertThat(llm.calls).hasSize(2);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT used FROM llm_quota_usage WHERE user_id=?",
                                Integer.class,
                                USER))
                .isEqualTo(2);
    }

    @Test
    void aiFailurePreservesPreviousGrowthButPublishesSituationNumbersAndDoesNotRetry() {
        completed("2026-10-20T00:00:00Z", 80, 80);
        completed("2026-11-28T00:00:00Z", 60, 40);
        batches.runForUser(USER, RUN.minusDays(1));
        var prior = batches.latest(USER, "growth");
        llm.fail = true;
        batches.runForUser(USER, RUN);
        int calls = llm.calls.size();
        batches.runForUser(USER, RUN);
        assertThat(llm.calls).hasSize(calls);
        assertThat(batches.latest(USER, "growth")).isEqualTo(prior);
        var situation = batches.latest(USER, "situation_comparison");
        assertThat(situation.periodEnd()).isEqualTo(RUN.minusDays(1));
        assertThat(situation.content().get(0).get("averageActualScore").asDouble()).isEqualTo(60);
        assertThat(situation.content().get(0).get("insight").isNull()).isTrue();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT status FROM report_batch_runs WHERE user_id=? AND"
                                    + " kind='growth' AND run_date=?",
                                String.class,
                                USER,
                                RUN))
                .isEqualTo("failed");
    }

    @Test
    void growthUsesPreviousFullMonthAndCurrentPartialMonthWithCorrectSign() {
        completed("2026-10-01T00:00:00Z", 70, 80);
        completed("2026-11-29T14:59:59Z", 70, 40);
        completed("2026-11-29T15:00:00Z", 100, 100);
        batches.runForUser(USER, RUN);
        var growth = batches.latest(USER, "growth");
        assertThat(growth.periodStart()).isEqualTo(LocalDate.of(2026, 10, 1));
        assertThat(growth.content().get("anxietyReductionRate").asDouble()).isEqualTo(50);
        assertThat(growth.content().get("direction").asString()).isEqualTo("DECREASED");
        assertThat(growth.content().get("currentMonthRecordCount").asInt()).isOne();
        assertThat(ReportBatchService.reduction(new BigDecimal("40"), new BigDecimal("80")))
                .isEqualByComparingTo("-100");
        assertThat(ReportBatchService.reduction(BigDecimal.ZERO, BigDecimal.TEN)).isNull();
        assertThat(ReportBatchService.reduction(null, BigDecimal.TEN)).isNull();
        assertThat(ReportBatchService.reduction(BigDecimal.TEN, BigDecimal.TEN))
                .isEqualByComparingTo("0");
    }

    @Test
    void firstOfMonthReportsEmptyCurrentPeriodWithoutTreatingMissingAsZero() {
        completed("2026-11-15T00:00:00Z", 60, 40);
        clock.set("2026-11-30T19:00:00Z");
        batches.runForUser(USER, LocalDate.of(2026, 12, 1));
        var growth = batches.latest(USER, "growth").content();
        assertThat(growth.get("previousMonth").asString()).isEqualTo("2026-11");
        assertThat(growth.get("currentMonthRecordCount").asInt()).isZero();
        assertThat(growth.get("currentMonthAverageActualScore").isNull()).isTrue();
        assertThat(growth.get("anxietyReductionRate").isNull()).isTrue();
        assertThat(growth.get("direction").isNull()).isTrue();
    }

    @Test
    void dataGenerationChangeDuringAiCannotResurrectOldSnapshot() {
        completed("2026-10-20T00:00:00Z", 80, 80);
        completed("2026-11-29T00:00:00Z", 60, 40);
        llm.beforeReturn =
                () ->
                        transaction(
                                () -> {
                                    jdbc.update(
                                            "UPDATE users SET data_generation=data_generation+1"
                                                + " WHERE id=?",
                                            USER);
                                    jdbc.update("DELETE FROM before_logs WHERE user_id=?", USER);
                                });
        batches.runForUser(USER, RUN);
        assertThat(batches.latest(USER, "situation_comparison").computedAt()).isNull();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM user_insights WHERE user_id=? AND"
                                    + " insight_type='situation_comparison'",
                                Integer.class,
                                USER))
                .isZero();
    }

    @Test
    void failureForOneUsersAiDoesNotPreventOtherUsersNumericReports() {
        completed("2026-11-25T00:00:00Z", 80, 40);
        llm.fail = true;
        jobs.daily();
        assertThat(batches.latest(USER, "situation_comparison").computedAt()).isNotNull();
        assertThat(batches.latest(OTHER, "distortion_stats").computedAt()).isNotNull();
    }

    @Test
    void historicalInactiveTagsAreExcludedWithoutDeletingEvidence() {
        long record = completed("2026-11-25T00:00:00Z", 80, 40);
        long tag =
                jdbc.queryForObject(
                        "SELECT id FROM distortion_tags WHERE active ORDER BY display_order LIMIT"
                            + " 1",
                        Long.class);
        tag(record, tag);
        try {
            jdbc.update("UPDATE distortion_tags SET active=false WHERE id=?", tag);
            batches.runForUser(USER, RUN);
            assertThat(batches.latest(USER, "distortion_stats").content().get("totalCount").asInt())
                    .isZero();
            assertThat(
                            batches.latest(USER, "distortion_stats")
                                    .content()
                                    .get("recordCount")
                                    .asInt())
                    .isOne();
        } finally {
            jdbc.update("UPDATE distortion_tags SET active=true WHERE id=?", tag);
        }
    }
}
