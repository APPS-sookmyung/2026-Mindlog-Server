package com.apps.mindlog.notification.service;

import com.apps.mindlog.global.error.ErrorType;
import com.apps.mindlog.global.error.exception.ApiException;
import com.apps.mindlog.global.security.AccountAccess;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Time;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalTime;
import java.util.Map;
import java.util.Set;

@Service
public class NotificationSettingsService {
    private final JdbcTemplate jdbc;
    private final AccountAccess accounts;
    private final Clock clock;

    public NotificationSettingsService(JdbcTemplate jdbc, AccountAccess accounts, Clock clock) {
        this.jdbc = jdbc;
        this.accounts = accounts;
        this.clock = clock;
    }

    public record Settings(String notificationTime, boolean afterReminderEnabled) {}

    @Transactional(readOnly = true)
    public Settings get(long id) {
        return jdbc.queryForObject(
                "SELECT COALESCE(notification_time,time '21:00'),after_reminder_enabled FROM users"
                    + " WHERE id=?",
                (rs, n) ->
                        new Settings(
                                rs.getTime(1)
                                        .toLocalTime()
                                        .format(
                                                java.time.format.DateTimeFormatter.ofPattern(
                                                        "HH:mm")),
                                rs.getBoolean(2)),
                id);
    }

    @Transactional
    public Settings update(long id, Map<String, Object> input) {
        if (input.isEmpty()
                || !Set.of("notificationTime", "afterReminderEnabled").containsAll(input.keySet()))
            throw invalid();
        LocalTime time = null;
        Boolean enabled = null;
        if (input.containsKey("notificationTime")) {
            if (!(input.get("notificationTime") instanceof String s)
                    || !s.matches("(?:[01][0-9]|2[0-3]):[0-5][0-9]")) throw invalid();
            time = LocalTime.parse((String) input.get("notificationTime"));
        }
        if (input.containsKey("afterReminderEnabled")) {
            if (!(input.get("afterReminderEnabled") instanceof Boolean b)) throw invalid();
            enabled = b;
        }
        accounts.lock(id).orElseThrow(() -> new ApiException(ErrorType.INVALID_TOKEN));
        jdbc.update(
                "UPDATE users SET"
                    + " notification_time=COALESCE(?,notification_time),after_reminder_enabled=COALESCE(?,after_reminder_enabled),updated_at=?"
                    + " WHERE id=?",
                time == null ? null : Time.valueOf(time),
                enabled,
                Timestamp.from(clock.instant()),
                id);
        return get(id);
    }

    private static ApiException invalid() {
        return new ApiException(ErrorType.VALIDATION_ERROR);
    }
}
