package com.apps.mindlog.notification.push;

import com.apps.mindlog.global.config.TimeConfig;
import com.apps.mindlog.global.monitoring.OperationsReporter;
import com.apps.mindlog.global.security.AccountAccess;
import com.apps.mindlog.notification.service.NotificationService;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;

@Service
public class PushDeliveryService {
    private final JdbcTemplate jdbc;
    private final AccountAccess accounts;
    private final NotificationService notifications;
    private final ObjectProvider<PushSender> senders;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final OperationsReporter errors;

    public PushDeliveryService(
            JdbcTemplate jdbc,
            AccountAccess accounts,
            NotificationService notifications,
            ObjectProvider<PushSender> senders,
            Clock clock,
            PlatformTransactionManager manager,
            OperationsReporter errors) {
        this.jdbc = jdbc;
        this.accounts = accounts;
        this.notifications = notifications;
        this.senders = senders;
        this.clock = clock;
        this.tx = new TransactionTemplate(manager);
        this.errors = errors;
    }

    public void reserve(long userId) {
        tx.executeWithoutResult(
                status -> {
                    var account = accounts.lock(userId);
                    if (account.isEmpty()) return;
                    var now = clock.instant();
                    var today = LocalDate.now(clock.withZone(TimeConfig.SEOUL));
                    LocalTime time =
                            jdbc.queryForObject(
                                            "SELECT COALESCE(notification_time,time '21:00') FROM"
                                                + " users WHERE id=?",
                                            java.sql.Time.class,
                                            userId)
                                    .toLocalTime();
                    if (LocalTime.now(clock.withZone(TimeConfig.SEOUL)).isBefore(time)) return;
                    var card = notifications.candidate(userId);
                    if (card == null) return;
                    // One reminder per account/device/date, even if the oldest candidate changes
                    // later that day.
                    jdbc.update(
                            """
INSERT INTO notification_deliveries(notification_id,device_token_id,channel,status,created_at,updated_at,
  delivery_date,recipient_user_id,data_generation,device_version,device_fingerprint)
SELECT ?,d.id,'push','pending',?,?,?,d.user_id,?,d.updated_at,encode(sha256(convert_to(d.token,'UTF8')),'hex') FROM device_tokens d
WHERE d.user_id=? AND EXISTS(SELECT 1 FROM refresh_sessions r WHERE r.device_token_id=d.id AND r.user_id=d.user_id
  AND r.revoked_at IS NULL AND r.expires_at>?) ON CONFLICT DO NOTHING
""",
                            card.id(),
                            Timestamp.from(now),
                            Timestamp.from(now),
                            today,
                            account.get().dataGeneration(),
                            userId,
                            Timestamp.from(now));
                });
    }

    public void drain() {
        if (senders.getIfAvailable() == null) return;
        // An interrupted send is uncertain; never automatically replay it and risk another
        // notification.
        jdbc.update(
                "UPDATE notification_deliveries SET"
                    + " status='failed',failure_code='INTERRUPTED',updated_at=? WHERE"
                    + " status='processing' AND updated_at<?",
                Timestamp.from(clock.instant()),
                Timestamp.from(clock.instant().minusSeconds(300)));
        for (Long id :
                jdbc.queryForList(
                        "SELECT id FROM notification_deliveries WHERE status='pending' ORDER BY id"
                            + " LIMIT 100",
                        Long.class)) send(id);
    }

    public void send(long id) {
        var sender = senders.getIfAvailable();
        if (sender == null) return;
        Boolean claimed =
                tx.execute(
                        status ->
                                jdbc.update(
                                                "UPDATE notification_deliveries SET"
                                                    + " status='processing',updated_at=? WHERE id=?"
                                                    + " AND status='pending'",
                                                Timestamp.from(clock.instant()),
                                                id)
                                        == 1);
        if (!Boolean.TRUE.equals(claimed)) return;
        try {
            tx.executeWithoutResult(
                    status -> {
                        var hint =
                                jdbc.query(
                                        "SELECT recipient_user_id,device_token_id,notification_id"
                                            + " FROM notification_deliveries WHERE id=?",
                                        rs ->
                                                rs.next()
                                                        ? new Long[] {
                                                            (Long) rs.getObject(1),
                                                            (Long) rs.getObject(2),
                                                            rs.getLong(3)
                                                        }
                                                        : null,
                                        id);
                        if (hint == null) return;
                        if (hint[0] == null || hint[1] == null) {
                            cancel(id);
                            return;
                        }
                        var account = accounts.lock(hint[0]);
                        if (account.isEmpty()) {
                            cancel(id);
                            return;
                        }
                        // The token is locked before sessions everywhere: ownership
                        // transfer/delete/logout either wins first or waits for this send.
                        var device =
                                jdbc.query(
                                        "SELECT token,updated_at FROM device_tokens WHERE id=? AND"
                                            + " user_id=? FOR UPDATE",
                                        rs ->
                                                rs.next()
                                                        ? new Device(
                                                                rs.getString(1), rs.getTimestamp(2))
                                                        : null,
                                        hint[1],
                                        hint[0]);
                        if (device == null) {
                            cancel(id);
                            return;
                        }
                        var valid =
                                jdbc.query(
                                        """
SELECT n.before_log_id FROM notification_deliveries d JOIN notifications n ON n.id=d.notification_id
JOIN before_logs b ON b.id=n.before_log_id JOIN users u ON u.id=n.user_id
WHERE d.id=? AND d.status='processing' AND d.recipient_user_id=? AND n.user_id=?
  AND d.data_generation=? AND d.device_version=? AND d.delivery_date=?
  AND n.status IN ('pending','shown') AND u.after_reminder_enabled AND n.scheduled_at<=?
  AND b.scheduled_at<=? AND COALESCE(u.notification_time,time '21:00')<=?
  AND NOT EXISTS(SELECT 1 FROM after_logs a WHERE a.before_log_id=b.id AND a.record_status='FINALIZED')
  AND EXISTS(SELECT 1 FROM refresh_sessions r WHERE r.device_token_id=d.device_token_id AND r.user_id=n.user_id AND r.revoked_at IS NULL AND r.expires_at>?)
FOR UPDATE OF d,n
""",
                                        rs -> rs.next() ? rs.getLong(1) : null,
                                        id,
                                        hint[0],
                                        hint[0],
                                        account.get().dataGeneration(),
                                        device.version(),
                                        LocalDate.now(clock.withZone(TimeConfig.SEOUL)),
                                        Timestamp.from(clock.instant()),
                                        LocalDate.now(clock.withZone(TimeConfig.SEOUL))
                                                .minusDays(3),
                                        java.sql.Time.valueOf(
                                                LocalTime.now(clock.withZone(TimeConfig.SEOUL))),
                                        Timestamp.from(clock.instant()));
                        if (valid == null) {
                            cancel(id);
                            return;
                        }
                        var result = sender.send(device.token(), hint[2], valid);
                        var now = Timestamp.from(clock.instant());
                        jdbc.update(
                                "UPDATE notification_deliveries SET"
                                    + " status=?,sent_at=?,failure_code=?,updated_at=? WHERE id=?",
                                result == PushSender.Outcome.SENT ? "sent" : "failed",
                                result == PushSender.Outcome.SENT ? now : null,
                                result == PushSender.Outcome.SENT ? null : result.name(),
                                now,
                                id);
                        if (result == PushSender.Outcome.INVALID_TOKEN)
                            jdbc.update(
                                    "DELETE FROM device_tokens WHERE id=? AND user_id=?",
                                    hint[1],
                                    hint[0]);
                        if (result != PushSender.Outcome.SENT)
                            errors.failure(
                                    hint[0],
                                    "after_push",
                                    LocalDate.now(clock.withZone(TimeConfig.SEOUL)),
                                    result.name());
                    });
        } catch (RuntimeException error) {
            jdbc.update(
                    "UPDATE notification_deliveries SET"
                        + " status='failed',failure_code='SEND_FAILED',updated_at=? WHERE id=? AND"
                        + " status='processing'",
                    Timestamp.from(clock.instant()),
                    id);
            // Original exception may contain a token or SQL values; never report it.
            errors.failure(
                    0,
                    "after_push",
                    LocalDate.now(clock.withZone(TimeConfig.SEOUL)),
                    "SEND_FAILED");
        }
    }

    private void cancel(long id) {
        jdbc.update(
                "UPDATE notification_deliveries SET status='cancelled',updated_at=? WHERE id=? AND"
                    + " status IN ('pending','processing')",
                Timestamp.from(clock.instant()),
                id);
    }

    private record Device(String token, Timestamp version) {
        @Override
        public String toString() {
            return "Device[redacted]";
        }
    }
}
