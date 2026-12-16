package com.apps.mindlog.notification.service;

import com.apps.mindlog.global.config.TimeConfig;
import com.apps.mindlog.global.error.ErrorType;
import com.apps.mindlog.global.error.exception.ApiException;
import com.apps.mindlog.global.security.AccountAccess;
import com.apps.mindlog.report.ReportQueries;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

@Service
public class NotificationService {
    private final JdbcTemplate jdbc;
    private final AccountAccess accounts;
    private final Clock clock;

    public NotificationService(JdbcTemplate jdbc, AccountAccess accounts, Clock clock) {
        this.jdbc = jdbc;
        this.accounts = accounts;
        this.clock = clock;
    }

    public record Card(
            long id,
            String type,
            long beforeLogId,
            String title,
            String subtitle,
            String targetScreen) {}

    public record Active(Card notification, OffsetDateTime suppressedUntil) {}

    public record Unread(boolean hasUnread, OffsetDateTime latestNotificationAt) {}

    public record Exposure(long id, String status, OffsetDateTime lastShownAt) {}

    public record Dismissal(
            long id, String status, OffsetDateTime dismissedAt, OffsetDateTime suppressedUntil) {}

    public record Item(
            long id,
            String type,
            String status,
            int priority,
            long beforeLogId,
            OffsetDateTime scheduledAt,
            OffsetDateTime dismissedAt,
            OffsetDateTime lastShownAt) {}

    public record History(List<Item> content, ReportQueries.Page page) {}

    private static final String ELIGIBLE =
            """
 n.user_id=? AND n.type='after_induce' AND n.status IN ('pending','shown') AND n.scheduled_at<=?
 AND u.after_reminder_enabled AND b.scheduled_at<=?
 AND NOT EXISTS(SELECT 1 FROM after_logs a WHERE a.before_log_id=b.id AND a.record_status='FINALIZED')
""";
    private static final String FROM =
            " FROM notifications n JOIN before_logs b ON b.id=n.before_log_id AND"
                + " b.user_id=n.user_id JOIN users u ON u.id=n.user_id ";

    /** Candidate creation is a scheduler command; GET endpoints never create or show a card. */
    @Transactional
    public void refreshCandidates(long userId) {
        if (accounts.lock(userId).isEmpty()) return;
        Instant now = clock.instant();
        LocalDate threshold = LocalDate.now(clock.withZone(TimeConfig.SEOUL)).minusDays(3);
        jdbc.update(
                """
UPDATE notifications n SET status='cancelled',updated_at=? WHERE n.user_id=? AND n.status IN ('pending','shown')
AND (EXISTS(SELECT 1 FROM after_logs a WHERE a.before_log_id=n.before_log_id AND a.record_status='FINALIZED')
  OR EXISTS(SELECT 1 FROM before_logs b WHERE b.id=n.before_log_id AND b.scheduled_at>?))
""",
                Timestamp.from(now),
                userId,
                threshold);
        jdbc.update(
                """
INSERT INTO notifications(user_id,type,priority,before_log_id,scheduled_at,dedup_key,status,created_at,updated_at)
SELECT b.user_id,'after_induce',1,b.id,(b.scheduled_at+3)::timestamp AT TIME ZONE 'Asia/Seoul',
       'after:'||b.id,'pending',?,? FROM before_logs b JOIN users u ON u.id=b.user_id
WHERE b.user_id=? AND b.scheduled_at<=? AND u.after_reminder_enabled
  AND NOT EXISTS(SELECT 1 FROM after_logs a WHERE a.before_log_id=b.id AND a.record_status='FINALIZED')
ON CONFLICT(user_id,dedup_key) DO NOTHING
""",
                Timestamp.from(now),
                Timestamp.from(now),
                userId,
                threshold);
    }

    @Transactional(readOnly = true)
    public Active active(long userId) {
        var suppressed =
                jdbc.query(
                        "SELECT suppressed_until FROM user_notification_states WHERE user_id=?",
                        rs -> rs.next() ? rs.getTimestamp(1) : null,
                        userId);
        if (suppressed != null && suppressed.toInstant().isAfter(clock.instant()))
            return new Active(null, at(suppressed));
        return new Active(candidate(userId), at(suppressed));
    }

    public Card candidate(long userId) {
        return jdbc.query(
                "SELECT n.id,n.before_log_id"
                        + FROM
                        + " WHERE "
                        + ELIGIBLE
                        + " ORDER BY b.scheduled_at,b.id LIMIT 1",
                rs ->
                        rs.next()
                                ? new Card(
                                        rs.getLong(1),
                                        "after_induce",
                                        rs.getLong(2),
                                        "저번 불안은 어땠나요?",
                                        "After를 기록해 볼까요?",
                                        "4-3-1")
                                : null,
                userId,
                Timestamp.from(clock.instant()),
                LocalDate.now(clock.withZone(TimeConfig.SEOUL)).minusDays(3));
    }

    @Transactional(readOnly = true)
    public Unread unread(long userId) {
        // Dismissal ends the card, not its unread history. Cancellation ends the outstanding
        // reminder.
        return jdbc.query(
                """
SELECT COALESCE(bool_or(n.read_at IS NULL),false),max(n.scheduled_at)
FROM notifications n JOIN users u ON u.id=n.user_id
WHERE n.user_id=? AND n.scheduled_at<=? AND n.status IN ('pending','shown','dismissed')
  AND n.type='after_induce' AND u.after_reminder_enabled
""",
                rs -> {
                    rs.next();
                    return new Unread(rs.getBoolean(1), at(rs.getTimestamp(2)));
                },
                userId,
                Timestamp.from(clock.instant()));
    }

    @Transactional
    public History history(long userId, String status, String type, int page, int requestedSize) {
        int size = ReportQueries.size(page, requestedSize);
        if (status != null
                        && !List.of("pending", "shown", "dismissed", "cancelled").contains(status)
                || type != null && !type.equals("after_induce")) throw invalid();
        lockAccount(userId);
        String where = " WHERE user_id=? AND scheduled_at<=?";
        var args = new ArrayList<Object>();
        args.add(userId);
        args.add(Timestamp.from(clock.instant()));
        if (status != null) {
            where += " AND status=?";
            args.add(status);
        }
        if (type != null) {
            where += " AND type=?";
            args.add(type);
        }
        long total =
                jdbc.queryForObject(
                        "SELECT count(*) FROM notifications" + where, Long.class, args.toArray());
        args.add(size);
        args.add((long) page * size);
        var rows =
                jdbc.query(
                        "SELECT * FROM notifications"
                                + where
                                + " ORDER BY scheduled_at DESC,id DESC LIMIT ? OFFSET ? FOR UPDATE",
                        (rs, n) ->
                                new Item(
                                        rs.getLong("id"),
                                        rs.getString("type"),
                                        rs.getString("status"),
                                        rs.getInt("priority"),
                                        rs.getLong("before_log_id"),
                                        at(rs.getTimestamp("scheduled_at")),
                                        at(rs.getTimestamp("dismissed_at")),
                                        at(rs.getTimestamp("last_shown_at"))),
                        args.toArray());
        // Only the returned page is marked read, including when 21 unread rows are paged 20 at a
        // time.
        for (var row : rows)
            jdbc.update(
                    "UPDATE notifications SET read_at=?,updated_at=? WHERE id=? AND user_id=? AND"
                        + " read_at IS NULL",
                    Timestamp.from(clock.instant()),
                    Timestamp.from(clock.instant()),
                    row.id(),
                    userId);
        return new History(rows, ReportQueries.Page.of(size, page, total));
    }

    @Transactional
    public Exposure expose(long userId, long id) {
        lockAccount(userId);
        var row = lockNotification(userId, id);
        var suppressed =
                jdbc.query(
                        "SELECT suppressed_until FROM user_notification_states WHERE user_id=? FOR"
                            + " UPDATE",
                        rs -> rs.next() ? rs.getTimestamp(1) : null,
                        userId);
        if (suppressed != null && suppressed.toInstant().isAfter(clock.instant())
                || !actionable(userId, id)) throw notActionable();
        if (row.status().equals("shown")) return new Exposure(id, "shown", row.lastShownAt());
        var now = Timestamp.from(clock.instant());
        jdbc.update(
                "UPDATE notifications SET status='shown',last_shown_at=?,updated_at=? WHERE id=?",
                now,
                now,
                id);
        return new Exposure(id, "shown", at(now));
    }

    @Transactional
    public Dismissal dismiss(long userId, long id) {
        lockAccount(userId);
        var row = lockNotification(userId, id);
        if (row.status().equals("dismissed"))
            return new Dismissal(
                    id, "dismissed", row.dismissedAt(), row.dismissedAt().plusSeconds(600));
        if (!actionable(userId, id)) throw notActionable();
        Instant now = clock.instant();
        jdbc.update(
                """
INSERT INTO user_notification_states(user_id,suppressed_until,updated_at) VALUES(?,?,?)
ON CONFLICT(user_id) DO UPDATE SET suppressed_until=EXCLUDED.suppressed_until,updated_at=EXCLUDED.updated_at
""",
                userId,
                Timestamp.from(now.plusSeconds(600)),
                Timestamp.from(now));
        jdbc.update(
                "UPDATE notifications SET status='dismissed',dismissed_at=?,updated_at=? WHERE"
                    + " id=?",
                Timestamp.from(now),
                Timestamp.from(now),
                id);
        return new Dismissal(
                id, "dismissed", at(Timestamp.from(now)), at(Timestamp.from(now.plusSeconds(600))));
    }

    private Item lockNotification(long userId, long id) {
        return jdbc.query(
                "SELECT * FROM notifications WHERE user_id=? AND id=? FOR UPDATE",
                rs -> {
                    if (!rs.next()) throw new ApiException(ErrorType.RESOURCE_NOT_FOUND);
                    return new Item(
                            id,
                            rs.getString("type"),
                            rs.getString("status"),
                            rs.getInt("priority"),
                            rs.getLong("before_log_id"),
                            at(rs.getTimestamp("scheduled_at")),
                            at(rs.getTimestamp("dismissed_at")),
                            at(rs.getTimestamp("last_shown_at")));
                },
                userId,
                id);
    }

    private boolean actionable(long userId, long id) {
        return !jdbc.query(
                        "SELECT n.id" + FROM + " WHERE " + ELIGIBLE + " AND n.id=?",
                        (rs, n) -> rs.getLong(1),
                        userId,
                        Timestamp.from(clock.instant()),
                        LocalDate.now(clock.withZone(TimeConfig.SEOUL)).minusDays(3),
                        id)
                .isEmpty();
    }

    private void lockAccount(long id) {
        accounts.lock(id).orElseThrow(() -> new ApiException(ErrorType.INVALID_TOKEN));
    }

    private static OffsetDateTime at(Timestamp value) {
        return ReportQueries.at(value);
    }

    private static ApiException invalid() {
        return new ApiException(ErrorType.VALIDATION_ERROR);
    }

    private static ApiException notActionable() {
        return new ApiException(ErrorType.NOTIFICATION_NOT_ACTIONABLE);
    }
}
