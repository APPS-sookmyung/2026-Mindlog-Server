package com.apps.mindlog.user.service;

import com.apps.mindlog.global.config.TimeConfig;
import com.apps.mindlog.global.error.ErrorType;
import com.apps.mindlog.global.error.exception.ApiException;
import com.apps.mindlog.global.security.AccountAccess;
import com.apps.mindlog.user.dto.AgreementRequest;
import com.apps.mindlog.user.dto.AgreementResponse;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AgreementService {
    private final AccountAccess accounts;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public AgreementService(AccountAccess accounts, JdbcTemplate jdbc, Clock clock) {
        this.accounts = accounts;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional
    public AgreementResponse record(AgreementRequest request) {
        long userId = accounts.current().id();
        Long lockedId = jdbc.query("SELECT id FROM users WHERE id=? AND account_status<>'deleting' FOR UPDATE",
                rs -> rs.next() ? rs.getLong(1) : null, userId);
        if (lockedId == null) throw new ApiException(ErrorType.INVALID_TOKEN);

        Instant now = Instant.now(clock);
        long agreementId = jdbc.queryForObject("""
                INSERT INTO user_agreements(user_id,agreement_type,agreement_version,agreed,agreed_at)
                VALUES(?,?,?,?,?) RETURNING id
                """, Long.class, userId, request.agreementType(), request.agreementVersion().strip(),
                request.agreed(), Timestamp.from(now));
        return new AgreementResponse(agreementId, request.agreementType(), request.agreementVersion().strip(),
                request.agreed(), OffsetDateTime.ofInstant(now, TimeConfig.SEOUL));
    }
}
