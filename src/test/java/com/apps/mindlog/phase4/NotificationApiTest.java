package com.apps.mindlog.phase4;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.apps.mindlog.notification.service.NotificationService;
import com.apps.mindlog.notification.service.NotificationSettingsService;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import java.util.Map;

class NotificationApiTest extends PhaseFourSupport {
    @Autowired NotificationService notifications;
    @Autowired NotificationSettingsService settings;

    long candidate(String scheduled) {
        return before("2026-11-01T00:00:00Z", scheduled, 50);
    }

    @Test
    void candidateAppearsAtThirdSeoulMidnightAndDraftDoesNotFinishIt() {
        long id = candidate("2026-11-27");
        after(id, null, null);
        clock.set("2026-11-29T14:59:59Z");
        notifications.refreshCandidates(USER);
        assertThat(notifications.active(USER).notification()).isNull();
        clock.advance(1);
        notifications.refreshCandidates(USER);
        notifications.refreshCandidates(USER);
        assertThat(notifications.active(USER).notification().beforeLogId()).isEqualTo(id);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM notifications WHERE user_id=?",
                                Integer.class,
                                USER))
                .isOne();
    }

    @Test
    void activeGetIsReadOnlyAndChoosesOldestBeforeDateThenId() throws Exception {
        candidate("2026-11-26");
        long oldest = candidate("2026-11-25");
        candidate("2026-11-25");
        mvc.perform(get("/api/notifications/active").headers(headers()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notification").isEmpty());
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM notifications WHERE user_id=?",
                                Integer.class,
                                USER))
                .isZero();
        notifications.refreshCandidates(USER);
        mvc.perform(get("/api/notifications/active").headers(headers()))
                .andExpect(jsonPath("$.notification.beforeLogId").value(oldest));
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM notifications WHERE user_id=? AND (read_at IS"
                                    + " NOT NULL OR last_shown_at IS NOT NULL)",
                                Integer.class,
                                USER))
                .isZero();
    }

    @Test
    void exposureIsIdempotentAndDoesNotReadHistory() throws Exception {
        candidate("2026-11-25");
        notifications.refreshCandidates(USER);
        long id = notifications.active(USER).notification().id();
        var first = notifications.expose(USER, id);
        clock.advance(10);
        assertThat(notifications.expose(USER, id)).isEqualTo(first);
        assertThat(notifications.unread(USER).hasUnread()).isTrue();
        mvc.perform(post("/api/notifications/{id}/exposures", id).headers(headers(OTHER)))
                .andExpect(status().isNotFound());
    }

    @Test
    void dismissalIsPermanentRepeatDoesNotExtendAndAnotherCardReturnsAt600Seconds()
            throws Exception {
        candidate("2026-11-25");
        long next = candidate("2026-11-26");
        notifications.refreshCandidates(USER);
        long id = notifications.active(USER).notification().id();
        var dismissed = notifications.dismiss(USER, id);
        assertThat(notifications.unread(USER).hasUnread()).isTrue();
        clock.advance(599);
        assertThat(notifications.active(USER).notification()).isNull();
        assertThat(notifications.dismiss(USER, id)).isEqualTo(dismissed);
        mvc.perform(post("/api/notifications/{id}/exposures", id).headers(headers()))
                .andExpect(status().isConflict());
        clock.advance(1);
        assertThat(notifications.active(USER).notification().beforeLogId()).isEqualTo(next);
        notifications.refreshCandidates(USER);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT status FROM notifications WHERE id=?", String.class, id))
                .isEqualTo("dismissed");
    }

    @Test
    void readingTwentyOfTwentyOneMarksOnlyReturnedPage() throws Exception {
        for (int i = 0; i < 21; i++) candidate("2026-11-25");
        notifications.refreshCandidates(USER);
        mvc.perform(get("/api/notifications").headers(headers()).param("size", "20"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.content.length()").value(20))
                .andExpect(jsonPath("$.page.totalElements").value(21));
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM notifications WHERE user_id=? AND read_at IS"
                                    + " NULL",
                                Integer.class,
                                USER))
                .isOne();
        assertThat(notifications.unread(USER).hasUnread()).isTrue();
        mvc.perform(get("/api/notifications").headers(headers()).param("page", "1"))
                .andExpect(status().isOk());
        assertThat(notifications.unread(USER).hasUnread()).isFalse();
    }

    @Test
    void finalizationAndReminderToggleChangeEligibilityWithoutRevivingDismissed() throws Exception {
        long before = candidate("2026-11-25");
        notifications.refreshCandidates(USER);
        long id = notifications.active(USER).notification().id();
        settings.update(USER, Map.of("afterReminderEnabled", false));
        assertThat(notifications.active(USER).notification()).isNull();
        assertThat(notifications.unread(USER).hasUnread()).isFalse();
        settings.update(USER, Map.of("afterReminderEnabled", true));
        assertThat(notifications.active(USER).notification().id()).isEqualTo(id);
        after(before, "2026-11-30T00:00:00Z", 0);
        notifications.refreshCandidates(USER);
        assertThat(notifications.active(USER).notification()).isNull();
        mvc.perform(post("/api/notifications/{id}/dismissal", id).headers(headers()))
                .andExpect(status().isConflict());
        assertThat(notifications.unread(USER).hasUnread()).isFalse();
    }

    @Test
    void settingsHandleMidnightAndRejectNullInvalidTimeOrWrongTypes() throws Exception {
        assertThat(settings.get(USER).notificationTime()).isEqualTo("21:00");
        mvc.perform(
                        patch("/api/notifications/settings")
                                .headers(headers())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"notificationTime\":\"00:00\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notificationTime").value("00:00"))
                .andExpect(jsonPath("$.afterReminderEnabled").value(true));
        for (String body :
                new String[] {
                    "{}",
                    "{\"notificationTime\":\"24:00\"}",
                    "{\"notificationTime\":null}",
                    "{\"afterReminderEnabled\":\"false\"}",
                    "{\"weeklyReportStartDay\":\"sun\"}"
                })
            mvc.perform(
                            patch("/api/notifications/settings")
                                    .headers(headers())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(body))
                    .andExpect(status().isBadRequest());
    }

    @Test
    void historyFiltersAndForeignDismissalAreValidated() throws Exception {
        candidate("2026-11-25");
        notifications.refreshCandidates(USER);
        long id = notifications.active(USER).notification().id();
        mvc.perform(post("/api/notifications/{id}/dismissal", id).headers(headers(OTHER)))
                .andExpect(status().isNotFound());
        for (String[] query :
                new String[][] {
                    {"type", "before_induce"}, {"status", "read"}, {"page", "-1"}, {"size", "0"}
                })
            mvc.perform(get("/api/notifications").headers(headers()).param(query[0], query[1]))
                    .andExpect(status().isBadRequest());
        assertThat(notifications.unread(USER).hasUnread()).isTrue();
    }

    @Test
    void homeUsesSameCardAndUnreadWithoutExposure() throws Exception {
        candidate("2026-11-25");
        notifications.refreshCandidates(USER);
        long id = notifications.active(USER).notification().id();
        mvc.perform(get("/api/home").headers(headers()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notificationCard.id").value(id))
                .andExpect(jsonPath("$.hasUnread").value(true));
        assertThat(
                        jdbc.queryForObject(
                                "SELECT last_shown_at FROM notifications WHERE id=?",
                                java.sql.Timestamp.class,
                                id))
                .isNull();
    }
}
