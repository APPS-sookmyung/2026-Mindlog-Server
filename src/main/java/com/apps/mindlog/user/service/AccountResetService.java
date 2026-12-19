package com.apps.mindlog.user.service;

import com.apps.mindlog.ai.job.JobStore;
import com.apps.mindlog.global.config.TimeConfig;
import com.apps.mindlog.global.error.ErrorType;
import com.apps.mindlog.global.error.exception.ApiException;
import com.apps.mindlog.global.idempotency.IdempotencyKeyFilter;
import com.apps.mindlog.global.idempotency.IdempotencyRecord;
import com.apps.mindlog.global.idempotency.IdempotencyService;
import com.apps.mindlog.global.security.AccountAccess;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

@Service
public class AccountResetService {
    private static final String OPERATION = "account-reset";

    private final AccountAccess accounts;
    private final JdbcTemplate jdbc;
    private final JobStore jobs;
    private final IdempotencyService idempotency;
    private final ObjectMapper json;
    private final Clock clock;

    public AccountResetService(AccountAccess accounts, JdbcTemplate jdbc, JobStore jobs,
            IdempotencyService idempotency, ObjectMapper json, Clock clock) {
        this.accounts = accounts;
        this.jdbc = jdbc;
        this.jobs = jobs;
        this.idempotency = idempotency;
        this.json = json;
        this.clock = clock;
    }

    public IdempotencyRecord reset(HttpServletRequest request) {
        AccountAccess.Account current = accounts.current();
        String key = IdempotencyKeyFilter.requireKey(request);

        // A fixed generation keeps a retry of the original reset key addressable after
        // the reset increments users.data_generation.
        var scope = new IdempotencyService.Scope(current.id(), 0, OPERATION);
        return idempotency.execute(scope, key, "{}",
                () -> accounts.lock(current.id()).orElseThrow(() -> new ApiException(ErrorType.INVALID_TOKEN)),
                () -> performReset(current.id()));
    }

    private IdempotencyRecord performReset(long userId) {
        var resetAt = OffsetDateTime.ofInstant(clock.instant(), TimeConfig.SEOUL);
        int updated = jdbc.update("""
                UPDATE users SET data_generation=data_generation+1
                WHERE id=? AND account_status IN ('active','onboarding')
                """, userId);
        if (updated != 1) throw new ApiException(ErrorType.INVALID_TOKEN);

        // The account row is locked by IdempotencyService before this action. AI jobs,
        // report batches and notifications take that same lock before committing results.
        jdbc.update("DELETE FROM before_logs WHERE user_id=?", userId);
        jdbc.update("DELETE FROM notifications WHERE user_id=?", userId);
        jdbc.update("DELETE FROM user_notification_states WHERE user_id=?", userId);
        jdbc.update("DELETE FROM user_insights WHERE user_id=?", userId);
        jdbc.update("DELETE FROM report_batch_runs WHERE user_id=?", userId);
        jobs.deleteForUser(userId);

        // Old idempotent responses may contain deleted record content. Keep reset receipts
        // so the same reset key can replay its original resetAt, and discard other responses.
        idempotency.deleteForUser(userId, OPERATION);

        try {
            String body = json.writeValueAsString(new ResetResponse(resetAt));
            return new IdempotencyRecord(200, body, Map.of("Content-Type", "application/json"));
        } catch (tools.jackson.core.JacksonException ex) {
            throw new IllegalStateException("Unable to serialize account reset response", ex);
        }
    }

    public record ResetResponse(OffsetDateTime resetAt) { }
}
