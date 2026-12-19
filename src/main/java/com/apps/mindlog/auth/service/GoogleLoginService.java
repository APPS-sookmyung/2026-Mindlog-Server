package com.apps.mindlog.auth.service;

import com.apps.mindlog.auth.dto.GoogleLoginRequest;
import com.apps.mindlog.auth.dto.GoogleLoginResponse;
import com.apps.mindlog.global.error.ErrorType;
import com.apps.mindlog.global.error.exception.ApiException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GoogleLoginService {
    private final JdbcTemplate jdbc;
    private final GoogleIdTokenVerifier verifier;
    private final SignupSessionIssuer sessions;
    private final Clock clock;

    public GoogleLoginService(JdbcTemplate jdbc, GoogleIdTokenVerifier verifier, SignupSessionIssuer sessions,
            com.apps.mindlog.global.security.AccessTokenCodec tokens, Clock clock) {
        this.jdbc = jdbc; this.verifier = verifier; this.sessions = sessions; this.clock = clock;
    }

    @Transactional
    public GoogleLoginResponse login(GoogleLoginRequest request) {
        if (!"google".equals(request.provider()) || request.idToken().isBlank() || request.deviceToken().isBlank())
            throw new ApiException(ErrorType.VALIDATION_ERROR);
        GoogleIdTokenVerifier.Identity identity = verifier.verify(request.idToken());
        String email = identity.email().strip().toLowerCase(Locale.ROOT);
        lockKey("google-login:" + identity.subject());
        lockKey("google-email:" + email);
        Account account = jdbc.query("""
                SELECT u.id,u.onboarding_completed
                FROM social_accounts s JOIN users u ON u.id=s.user_id
                WHERE s.provider='google' AND s.provider_uid=? AND u.account_status IN ('active','onboarding')
                FOR UPDATE OF u
                """, rs -> rs.next() ? new Account(rs.getLong(1), rs.getBoolean(2)) : null, identity.subject());
        boolean newUser = false;
        if (account == null) {
            Boolean emailExists = jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM users WHERE lower(email)=?)", Boolean.class, email);
            if (Boolean.TRUE.equals(emailExists)) throw new ApiException(ErrorType.EMAIL_ALREADY_EXISTS);
            Instant now = Instant.now(clock);
            Long representativeCharacterId = jdbc.queryForObject(
                    "SELECT id FROM emotion_characters WHERE active ORDER BY display_order,id LIMIT 1", Long.class);
            if (representativeCharacterId == null) throw new ApiException(ErrorType.INTERNAL_ERROR);
            String nickname = identity.name() == null || identity.name().isBlank()
                    ? email.substring(0, email.indexOf('@')) : identity.name().strip();
            if (nickname.length() > 20) nickname = nickname.substring(0, 20);
            long userId = jdbc.queryForObject("""
                    INSERT INTO users(email,password_hash,nickname,representative_character_id,gender,birth_year,
                        onboarding_completed,data_generation,account_status,after_reminder_enabled,weekly_report_start_day,created_at,updated_at)
                    VALUES(?,NULL,?,?,NULL,NULL,false,0,'onboarding',true,'sun',?,?) RETURNING id
                    """, Long.class, email, nickname, representativeCharacterId, Timestamp.from(now), Timestamp.from(now));
            jdbc.update("INSERT INTO social_accounts(user_id,provider,provider_uid,connected_at) VALUES(?,'google',?,?)",
                    userId, identity.subject(), Timestamp.from(now));
            account = new Account(userId, false);
            newUser = true;
        }
        var issued = sessions.issue(account.id(), request.deviceToken());
        return new GoogleLoginResponse(issued.accessToken(), issued.refreshToken(), issued.expiresIn(), newUser);
    }
    private void lockKey(String key) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtext(?))", rs -> { rs.next(); return null; }, key);
    }
    private record Account(long id, boolean onboardingCompleted) { }
}
