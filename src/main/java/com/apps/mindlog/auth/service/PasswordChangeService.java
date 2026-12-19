package com.apps.mindlog.auth.service;

import com.apps.mindlog.auth.dto.PasswordChangeRequest;
import com.apps.mindlog.global.error.ErrorType;
import com.apps.mindlog.global.error.exception.ApiException;
import com.apps.mindlog.global.idempotency.IdempotencyKeyFilter;
import com.apps.mindlog.global.idempotency.IdempotencyRecord;
import com.apps.mindlog.global.idempotency.IdempotencyService;
import com.apps.mindlog.global.security.AccountAccess;
import jakarta.servlet.http.HttpServletRequest;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

@Service
public class PasswordChangeService {
    private static final BCryptPasswordEncoder PASSWORDS = new BCryptPasswordEncoder();

    private final AccountAccess accounts;
    private final JdbcTemplate jdbc;
    private final IdempotencyService idempotency;
    private final ObjectMapper json;
    private final Clock clock;

    public PasswordChangeService(AccountAccess accounts, JdbcTemplate jdbc, IdempotencyService idempotency,
            ObjectMapper json, Clock clock) {
        this.accounts = accounts;
        this.jdbc = jdbc;
        this.idempotency = idempotency;
        this.json = json;
        this.clock = clock;
    }

    public IdempotencyRecord change(long userId, long currentSessionId, PasswordChangeRequest request,
            HttpServletRequest servletRequest) {
        if (currentSessionId <= 0) throw new ApiException(ErrorType.INVALID_TOKEN);
        AccountAccess.Account account = accounts.current();
        if (account.id() != userId) throw new ApiException(ErrorType.INVALID_TOKEN);

        String key = IdempotencyKeyFilter.requireKey(servletRequest);
        String requestJson;
        try {
            requestJson = json.writeValueAsString(request);
        } catch (tools.jackson.core.JacksonException ex) {
            throw new IllegalStateException("Unable to serialize password change request", ex);
        }

        var scope = new IdempotencyService.Scope(userId, account.dataGeneration(), "password-change");
        return idempotency.execute(scope, key, requestJson,
                () -> {
                    accounts.lock(userId).orElseThrow(() -> new ApiException(ErrorType.INVALID_TOKEN));
                    lockCurrentSession(userId, currentSessionId);
                },
                () -> updatePassword(userId, currentSessionId, request));
    }

    private IdempotencyRecord updatePassword(long userId, long currentSessionId, PasswordChangeRequest request) {
        if (!Objects.equals(request.newPassword(), request.newPasswordConfirm()))
            throw new ApiException(ErrorType.VALIDATION_ERROR, "New password confirmation does not match");

        Credential credential = jdbc.query("""
                SELECT password_hash FROM users
                WHERE id=? AND account_status IN ('active','onboarding')
                """, rs -> rs.next() ? new Credential(rs.getString(1)) : null, userId);
        if (credential == null) throw new ApiException(ErrorType.INVALID_TOKEN);
        if (credential.passwordHash() == null) throw new ApiException(ErrorType.SOCIAL_ACCOUNT_ONLY);
        if (!PASSWORDS.matches(request.currentPassword(), credential.passwordHash()))
            throw new ApiException(ErrorType.CURRENT_PASSWORD_MISMATCH);
        if (PASSWORDS.matches(request.newPassword(), credential.passwordHash()))
            throw new ApiException(ErrorType.VALIDATION_ERROR, "New password must differ from the current password");

        Instant now = Instant.now(clock);
        Timestamp changedAt = Timestamp.from(now);
        int changed = jdbc.update("""
                UPDATE users SET password_hash=?,password_changed_at=?,updated_at=?
                WHERE id=? AND account_status IN ('active','onboarding')
                """, PASSWORDS.encode(request.newPassword()), changedAt, changedAt, userId);
        if (changed != 1) throw new ApiException(ErrorType.INVALID_TOKEN);

        jdbc.update("""
                UPDATE refresh_sessions SET revoked_at=?
                WHERE user_id=? AND id<>? AND revoked_at IS NULL
                """, changedAt, userId, currentSessionId);
        jdbc.update("""
                DELETE FROM device_tokens d
                WHERE d.user_id=?
                  AND EXISTS (
                      SELECT 1 FROM refresh_sessions r
                      WHERE r.user_id=d.user_id AND r.device_token_id=d.id AND r.id<>?
                  )
                  AND NOT EXISTS (
                      SELECT 1 FROM refresh_sessions r
                      WHERE r.device_token_id=d.id AND r.revoked_at IS NULL AND r.expires_at>?
                  )
                """, userId, currentSessionId, changedAt);

        return new IdempotencyRecord(204, "", Map.of());
    }

    private void lockCurrentSession(long userId, long sessionId) {
        Instant now = Instant.now(clock);
        Long activeSessionId = jdbc.query("""
                SELECT id FROM refresh_sessions
                WHERE id=? AND user_id=? AND revoked_at IS NULL AND expires_at>?
                FOR UPDATE
                """, rs -> rs.next() ? rs.getLong(1) : null,
                sessionId, userId, Timestamp.from(now));
        if (activeSessionId == null) throw new ApiException(ErrorType.INVALID_TOKEN);
    }

    private record Credential(String passwordHash) { }
}
