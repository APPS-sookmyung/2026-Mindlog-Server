package com.apps.mindlog.phase4;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.Test;

class ReportApiTest extends PhaseFourSupport {
    @Test
    void calendarAndDailyUseSeoulEventsExcludeDraftsAndOtherUsers() throws Exception {
        long pair = before("2024-02-28T15:00:00Z", "2024-02-29", 80);
        after(pair, "2024-02-29T14:59:59Z", 0);
        after(before("2024-02-29T15:00:00Z", "2024-03-01", 50), null, null);
        after(
                before(OTHER, "2024-02-27T15:00:00Z", "2024-02-28", 70, 1),
                "2024-02-28T01:00:00Z",
                20);
        mvc.perform(get("/api/reports/calendar").param("month", "2024-02").headers(headers()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.days.length()").value(1))
                .andExpect(jsonPath("$.days[0].date").value("2024-02-29"))
                .andExpect(jsonPath("$.days[0].hasBeforeLog").value(true))
                .andExpect(jsonPath("$.days[0].hasAfterLog").value(true));
        mvc.perform(
                        get("/api/reports/daily-records")
                                .param("date", "2024-02-29")
                                .headers(headers()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.records.length()").value(2))
                .andExpect(jsonPath("$.records[0].recordType").value("AFTER"))
                .andExpect(jsonPath("$.records[1].recordType").value("BEFORE"))
                .andExpect(jsonPath("$.records[0].beforeLogId").value(pair));
    }

    @Test
    void historyCountsAllBeforeRowsButFiltersAndPagesContent() throws Exception {
        before("2026-10-31T14:59:59Z", "2026-10-31", 70);
        long finished = before("2026-10-31T15:00:00Z", "2026-11-01", 80);
        after(finished, "2026-11-02T00:00:00Z", 0);
        long draft = before("2026-11-15T00:00:00Z", "2026-11-15", 60);
        after(draft, null, null);
        before(OTHER, "2026-11-15T00:00:00Z", "2026-11-15", 70, 1);
        mvc.perform(
                        get("/api/reports/logs")
                                .headers(headers())
                                .param("from", "2026-11-01")
                                .param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalRecordCount").value(3))
                .andExpect(jsonPath("$.page.totalElements").value(2))
                .andExpect(jsonPath("$.page.totalPages").value(2))
                .andExpect(jsonPath("$.content[0].recordStatus").value("DRAFT"))
                .andExpect(jsonPath("$.content[0].actualScore").isEmpty())
                .andExpect(jsonPath("$.content[0].hasFinalDiary").value(false));
        mvc.perform(
                        get("/api/reports/logs")
                                .headers(headers())
                                .param("from", "2026-11-01")
                                .param("size", "1")
                                .param("page", "1"))
                .andExpect(jsonPath("$.content[0].actualScore").value(0))
                .andExpect(jsonPath("$.content[0].description").value("첫 줄"))
                .andExpect(jsonPath("$.content[0].hasFinalDiary").value(true));
    }

    @Test
    void historyClampsSizeAndRejectsInvalidFilters() throws Exception {
        mvc.perform(get("/api/reports/logs").headers(headers()).param("size", "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.size").value(100));
        for (String[] query :
                new String[][] {
                    {"page", "-1"},
                    {"size", "0"},
                    {"situationTypeId", "9999999"},
                    {"from", "bad-date"}
                })
            mvc.perform(get("/api/reports/logs").headers(headers()).param(query[0], query[1]))
                    .andExpect(status().isBadRequest());
        mvc.perform(
                        get("/api/reports/logs")
                                .headers(headers())
                                .param("from", "2026-12-01")
                                .param("to", "2026-11-01"))
                .andExpect(status().isBadRequest());
        for (String month : new String[] {"2026-13", "2026-1", "0000-01"})
            mvc.perform(get("/api/reports/calendar").headers(headers()).param("month", month))
                    .andExpect(status().isBadRequest());
    }

    @Test
    void homeAndReportShareWeeklyContractIncludingMissingPreviousAndZero() throws Exception {
        after(before("2026-11-30T00:00:00Z", "2026-11-30", 80), "2026-11-30T01:00:00Z", 0);
        String report =
                mvc.perform(get("/api/reports/weekly-summary").headers(headers()))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.averageActualScore").value(0))
                        .andExpect(jsonPath("$.differencePoints").isEmpty())
                        .andExpect(jsonPath("$.trend").value("NO_PREVIOUS"))
                        .andExpect(jsonPath("$.dailyBars[0].dayOfWeek").value("MON"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        String home =
                mvc.perform(get("/api/home").headers(headers()))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        assertThat(json.readTree(home).get("weeklySummary")).isEqualTo(json.readTree(report));
    }

    @Test
    void yearBoundaryCalendarHasOnlyItsOwnMonth() throws Exception {
        before("2026-12-31T14:59:59Z", "2026-12-31", 50);
        before("2026-12-31T15:00:00Z", "2027-01-01", 50);
        mvc.perform(get("/api/reports/calendar").headers(headers()).param("month", "2027-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.days.length()").value(1))
                .andExpect(jsonPath("$.days[0].date").value("2027-01-01"));
    }

    @Test
    void reportsEnforceAuthenticationVersionAndOnboarding() throws Exception {
        mvc.perform(get("/api/reports/weekly-summary").header("X-API-Version", "1"))
                .andExpect(status().isUnauthorized());
        var noVersion = headers();
        noVersion.remove("X-API-Version");
        mvc.perform(get("/api/reports/weekly-summary").headers(noVersion))
                .andExpect(status().isBadRequest());
        jdbc.update("UPDATE users SET onboarding_completed=false WHERE id=?", USER);
        mvc.perform(get("/api/reports/weekly-summary").headers(headers()))
                .andExpect(status().isConflict());
    }

    @Test
    void latestComputedEndpointsDistinguishUncomputedFromEmpty() throws Exception {
        for (String path : new String[] {"distortion-stats", "situation-comparisons", "growth"})
            mvc.perform(get("/api/reports/" + path).headers(headers()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.computedAt").isEmpty())
                    .andExpect(jsonPath("$.content").isEmpty());
    }

    @Test
    void realJwtAndBeforeAdapterConnectAfterDraftToHomeAndReports() throws Exception {
        long b = before("2026-11-01T00:00:00Z", "2026-11-01", 80);
        mvc.perform(
                        post("/api/after-logs")
                                .headers(headers())
                                .contentType("application/json")
                                .content(
                                        "{\"beforeLogId\":"
                                                + b
                                                + ",\"freeWriting\":\"실제 연결"
                                                + " 확인\",\"bodySymptomIds\":[1]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.recordStatus").value("DRAFT"));
        mvc.perform(get("/api/reports/logs").headers(headers()))
                .andExpect(jsonPath("$.content[0].recordStatus").value("DRAFT"));
        mvc.perform(get("/api/home").headers(headers()))
                .andExpect(jsonPath("$.recentRecords[0].recordStatus").value("DRAFT"));
        mvc.perform(
                        post("/api/after-logs")
                                .headers(headers(OTHER))
                                .contentType("application/json")
                                .content(
                                        "{\"beforeLogId\":"
                                                + b
                                                + ",\"freeWriting\":\"접근"
                                                + " 불가\",\"bodySymptomIds\":[1]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.afterLogId").doesNotExist());
    }
}
