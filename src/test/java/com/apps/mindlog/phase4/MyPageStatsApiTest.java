package com.apps.mindlog.phase4;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;

class MyPageStatsApiTest extends PhaseFourSupport {
    @Test
    void returnsSeoulSignupDayBeforeCountFinalizedAverageAndCurrentStreak() throws Exception {
        // Seoul signup date is Oct 2, and the test clock's Seoul date is Nov 30: D+60.
        jdbc.update(
                "UPDATE users SET created_at=? WHERE id=?",
                stamp("2026-10-01T15:30:00Z"),
                USER);

        long dayBeforeYesterday = before("2026-11-28T03:00:00Z", "2026-11-28", 80);
        long yesterday = before("2026-11-29T03:00:00Z", "2026-11-29", 50);
        long todayOne = before("2026-11-30T03:00:00Z", "2026-11-30", 50);
        before("2026-11-30T04:00:00Z", "2026-11-30", 60);
        after(dayBeforeYesterday, "2026-11-28T04:00:00Z", 45); // gap -35
        after(yesterday, "2026-11-29T04:00:00Z", 70); // gap +20
        after(todayOne, null, null); // DRAFT is excluded from the average

        mvc.perform(get("/api/users/me/stats").headers(headers()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.daysSinceSignup").value(60))
                .andExpect(jsonPath("$.beforeRecordCount").value(4))
                .andExpect(jsonPath("$.averageScoreGap").value(-7.5))
                .andExpect(jsonPath("$.consecutiveRecordDays").value(3));
    }

    @Test
    void returnsNullAverageWhenThereAreNoFinalizedRecords() throws Exception {
        long draft = before("2026-11-30T03:00:00Z", "2026-11-30", 80);
        after(draft, null, null);

        mvc.perform(get("/api/users/me/stats").headers(headers()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.beforeRecordCount").value(1))
                .andExpect(jsonPath("$.averageScoreGap").isEmpty())
                .andExpect(jsonPath("$.consecutiveRecordDays").value(1));
    }

    @Test
    void requiresAuthentication() throws Exception {
        mvc.perform(get("/api/users/me/stats").header("X-API-Version", "1"))
                .andExpect(status().isUnauthorized());
    }
}
