package com.apps.mindlog.phase4;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.apps.mindlog.auth.service.SessionLifecycleService;
import com.apps.mindlog.notification.push.PushDeliveryService;
import com.apps.mindlog.notification.push.PushSender;
import com.apps.mindlog.notification.service.DeviceTokenService;
import com.apps.mindlog.notification.service.NotificationService;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

class PushDeliveryTest extends PhaseFourSupport {
    @Autowired PushDeliveryService deliveries;
    @Autowired NotificationService notifications;
    @Autowired DeviceTokenService devices;
    @Autowired SessionLifecycleService lifecycle;

    long prepare() {
        long b = before("2026-11-01T00:00:00Z", "2026-11-25", 50);
        notifications.refreshCandidates(USER);
        return b;
    }

    @Test
    void sendsOncePerLiveDevicePerDateAndCanSendOnNextDay() {
        prepare();
        device(USER, "phone");
        device(USER, "tablet");
        deliveries.reserve(USER);
        deliveries.reserve(USER);
        deliveries.drain();
        deliveries.drain();
        assertThat(push.tokens).containsExactlyInAnyOrder("phone", "tablet");
        clock.advance(86400);
        deliveries.reserve(USER);
        deliveries.drain();
        assertThat(push.tokens).hasSize(4);
    }

    @Test
    void respectsNotificationTimeIncludingMidnight() {
        prepare();
        device(USER, "phone");
        clock.set("2026-11-30T11:59:59Z");
        deliveries.reserve(USER);
        deliveries.drain();
        assertThat(push.tokens).isEmpty();
        clock.advance(1);
        deliveries.reserve(USER);
        deliveries.drain();
        assertThat(push.tokens).containsExactly("phone");
        jdbc.update("UPDATE users SET notification_time=time '00:00' WHERE id=?", USER);
        clock.set("2026-11-30T15:00:00Z");
        deliveries.reserve(USER);
        deliveries.drain();
        assertThat(push.tokens).hasSize(2);
    }

    @Test
    void tokenDeletionCancelsAlreadyPendingDelivery() {
        prepare();
        device(USER, "phone");
        deliveries.reserve(USER);
        devices.delete(USER, "phone");
        deliveries.drain();
        assertThat(push.tokens).isEmpty();
        assertThat(pending()).isZero();
    }

    @Test
    void accountTransferDetachesOldSessionsAndCancelsOldRecipientsPendingDelivery() {
        prepare();
        long oldSession = device(USER, "shared");
        deliveries.reserve(USER);
        device(OTHER, "shared");
        lifecycle.logout(USER, oldSession);
        deliveries.drain();
        assertThat(push.tokens).isEmpty();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT user_id FROM device_tokens WHERE token='shared'",
                                Long.class))
                .isEqualTo(OTHER);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT device_token_id FROM refresh_sessions WHERE id=?",
                                Long.class,
                                oldSession))
                .isNull();
    }

    @Test
    void logoutBlocksPendingPushAndKeepsAnotherDevicesSession() {
        prepare();
        long one = device(USER, "one");
        device(USER, "two");
        deliveries.reserve(USER);
        lifecycle.logout(USER, one);
        deliveries.drain();
        assertThat(push.tokens).containsExactly("two");
    }

    @Test
    void sharedTokenRemainsEligibleWhileAnotherSessionIsActive() {
        prepare();
        long first = device(USER, "shared");
        device(USER, "shared");
        deliveries.reserve(USER);
        lifecycle.logout(USER, first);
        deliveries.drain();
        assertThat(push.tokens).containsExactly("shared");
    }

    @Test
    void logoutAndReregisterSameTokenDoesNotRepeatTodaysPush() {
        prepare();
        long session = device(USER, "same");
        deliveries.reserve(USER);
        deliveries.drain();
        lifecycle.logout(USER, session);
        device(USER, "same");
        deliveries.reserve(USER);
        deliveries.drain();
        assertThat(push.tokens).containsExactly("same");
    }

    @Test
    void twoWorkersCannotSendTheSameReservationTwice() throws Exception {
        prepare();
        device(USER, "one");
        deliveries.reserve(USER);
        long id =
                jdbc.queryForObject(
                        "SELECT id FROM notification_deliveries WHERE recipient_user_id=?",
                        Long.class,
                        USER);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new java.util.concurrent.CountDownLatch(1);
            var one =
                    executor.submit(
                            () -> {
                                start.await();
                                deliveries.send(id);
                                return 0;
                            });
            var two =
                    executor.submit(
                            () -> {
                                start.await();
                                deliveries.send(id);
                                return 0;
                            });
            start.countDown();
            one.get(10, java.util.concurrent.TimeUnit.SECONDS);
            two.get(10, java.util.concurrent.TimeUnit.SECONDS);
        }
        assertThat(push.tokens).containsExactly("one");
    }

    @Test
    void rotationRechecksOldSessionsWithoutDeletingOtherDevices() {
        prepare();
        long session = device(USER, "old");
        device(USER, "tablet");
        deliveries.reserve(USER);
        devices.register(USER, session, "new", "android");
        deliveries.drain();
        assertThat(push.tokens).containsExactly("tablet");
        deliveries.reserve(USER);
        deliveries.drain();
        assertThat(push.tokens).containsExactly("tablet", "new");
    }

    @Test
    void finalizedRecordDisabledRemindersAndResetGenerationCancelReservedPushes() {
        long b = prepare();
        device(USER, "one");
        deliveries.reserve(USER);
        after(b, "2026-11-30T01:00:00Z", 0);
        deliveries.drain();
        assertThat(push.tokens).isEmpty();
        jdbc.update("DELETE FROM notification_deliveries WHERE recipient_user_id=?", USER);
        jdbc.update("DELETE FROM after_logs WHERE before_log_id=?", b);
        deliveries.reserve(USER);
        jdbc.update("UPDATE users SET after_reminder_enabled=false WHERE id=?", USER);
        deliveries.drain();
        assertThat(push.tokens).isEmpty();
        jdbc.update("DELETE FROM notification_deliveries WHERE recipient_user_id=?", USER);
        jdbc.update("UPDATE users SET after_reminder_enabled=true WHERE id=?", USER);
        deliveries.reserve(USER);
        jdbc.update("UPDATE users SET data_generation=data_generation+1 WHERE id=?", USER);
        deliveries.drain();
        assertThat(push.tokens).isEmpty();
    }

    @Test
    void invalidTokenIsRemovedAndFailedSendsAreNotAutomaticallyRetried() {
        prepare();
        device(USER, "invalid");
        push.result = PushSender.Outcome.INVALID_TOKEN;
        deliveries.reserve(USER);
        deliveries.drain();
        deliveries.drain();
        assertThat(push.tokens).containsExactly("invalid");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM device_tokens WHERE user_id=?",
                                Integer.class,
                                USER))
                .isZero();
    }

    @Test
    void interruptedProcessingAndUnavailableProviderAreNeverReplayed() {
        prepare();
        device(USER, "one");
        deliveries.reserve(USER);
        jdbc.update(
                "UPDATE notification_deliveries SET status='processing',updated_at=? WHERE"
                    + " recipient_user_id=?",
                stamp("2026-11-30T00:00:00Z"),
                USER);
        deliveries.drain();
        assertThat(push.tokens).isEmpty();
        assertThat(pending()).isZero();
        device(USER, "two");
        push.result = PushSender.Outcome.UNAVAILABLE;
        deliveries.reserve(USER);
        deliveries.drain();
        deliveries.drain();
        assertThat(push.tokens).containsExactly("two");
    }

    @Test
    void deviceApiRequiresLiveSessionAndDeletesOnlyOwnedToken() throws Exception {
        long sid = device(USER, "one");
        device(OTHER, "foreign");
        var h = headers();
        h.setBearerAuth(tokens.issue(USER, sid, clock.instant()));
        mvc.perform(
                        put("/api/notifications/device-tokens")
                                .headers(h)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"deviceToken\":\"new\",\"platform\":\"android\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deviceToken").value("new"));
        for (String token : new String[] {"foreign", "absent"})
            mvc.perform(
                            delete("/api/notifications/device-tokens")
                                    .headers(h)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"deviceToken\":\"" + token + "\"}"))
                    .andExpect(status().isNoContent());
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM device_tokens WHERE user_id=?",
                                Integer.class,
                                OTHER))
                .isOne();
        mvc.perform(
                        put("/api/notifications/device-tokens")
                                .headers(headers())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"deviceToken\":\"bad\",\"platform\":\"ios\"}"))
                .andExpect(status().isUnauthorized());
    }

    private int pending() {
        return jdbc.queryForObject(
                "SELECT count(*) FROM notification_deliveries WHERE recipient_user_id=? AND status"
                    + " IN ('pending','processing')",
                Integer.class,
                USER);
    }
}
