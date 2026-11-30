package com.apps.mindlog.notification.service;

import com.apps.mindlog.global.error.ErrorType;
import com.apps.mindlog.global.error.exception.ApiException;
import com.apps.mindlog.report.ReportQueries;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;

@Service
public class DeviceTokenService {
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public DeviceTokenService(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public record Registered(String deviceToken, String platform, OffsetDateTime updatedAt) {}

    /** Existing token row is locked before sessions, matching delivery/logout ordering. */
    @Transactional
    public Registered register(long userId, long sessionId, String token, String platform) {
        long id = registerForLogin(userId, token, platform);
        if (sessionId <= 0) throw new ApiException(ErrorType.INVALID_TOKEN);
        int changed =
                jdbc.update(
                        "UPDATE refresh_sessions SET device_token_id=? WHERE id=? AND user_id=? AND"
                            + " revoked_at IS NULL AND expires_at>?",
                        id,
                        sessionId,
                        userId,
                        Timestamp.from(clock.instant()));
        if (changed != 1) throw new ApiException(ErrorType.INVALID_TOKEN);
        // Rotation detaches the former token from this session. A token with no live
        // session is excluded again at delivery time; other devices remain untouched.
        return jdbc.queryForObject(
                "SELECT token,platform,updated_at FROM device_tokens WHERE id=?",
                (rs, n) ->
                        new Registered(
                                rs.getString(1),
                                rs.getString(2),
                                ReportQueries.at(rs.getTimestamp(3))),
                id);
    }

    @Transactional
    public long registerForLogin(long userId, String token, String platform) {
        if (token == null
                || token.isBlank()
                || token.length() > 4096
                || !List.of("ios", "android", "web").contains(platform))
            throw new ApiException(ErrorType.VALIDATION_ERROR);
        var now = Timestamp.from(clock.instant());
        // Advisory lock also serializes two first registrations of the same token.
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?,93))", rs -> null, token);
        var old =
                jdbc.query(
                        "SELECT id,user_id FROM device_tokens WHERE token=? FOR UPDATE",
                        rs -> rs.next() ? new long[] {rs.getLong(1), rs.getLong(2)} : null,
                        token);
        if (old != null && old[1] != userId) {
            jdbc.update(
                    "UPDATE refresh_sessions SET device_token_id=NULL WHERE device_token_id=?",
                    old[0]);
            jdbc.update(
                    "UPDATE notification_deliveries SET status='cancelled',updated_at=? WHERE"
                        + " device_token_id=? AND status IN ('pending','processing')",
                    now,
                    old[0]);
        }
        return jdbc.queryForObject(
                """
INSERT INTO device_tokens(user_id,token,platform,created_at,updated_at) VALUES(?,?,?,?,?)
ON CONFLICT(token) DO UPDATE SET user_id=EXCLUDED.user_id,platform=EXCLUDED.platform,
  updated_at=CASE WHEN device_tokens.user_id<>EXCLUDED.user_id OR device_tokens.platform<>EXCLUDED.platform
                  THEN EXCLUDED.updated_at ELSE device_tokens.updated_at END RETURNING id
""",
                Long.class,
                userId,
                token,
                platform,
                now,
                now);
    }

    @Transactional
    public void delete(long userId, String token) {
        jdbc.query(
                "SELECT id FROM device_tokens WHERE token=? AND user_id=? FOR UPDATE",
                rs -> null,
                token,
                userId);
        jdbc.update(
                "UPDATE notification_deliveries SET status='cancelled',updated_at=? WHERE"
                    + " device_token_id IN (SELECT id FROM device_tokens WHERE token=? AND"
                    + " user_id=?) AND status IN ('pending','processing')",
                Timestamp.from(clock.instant()),
                token,
                userId);
        jdbc.update("DELETE FROM device_tokens WHERE token=? AND user_id=?", token, userId);
    }
}
