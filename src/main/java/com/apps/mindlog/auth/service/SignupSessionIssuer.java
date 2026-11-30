package com.apps.mindlog.auth.service;

import com.apps.mindlog.global.security.AccessTokenCodec;
import com.apps.mindlog.notification.service.DeviceTokenService;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;

/** Issues hashed refresh sessions for signup and login. */
@Service
public class SignupSessionIssuer {
    public static final long ACCESS_TOKEN_SECONDS = 3600;
    private static final Duration REFRESH_LIFETIME = Duration.ofDays(30);
    private static final SecureRandom RANDOM = new SecureRandom();
    private final JdbcTemplate jdbc;
    private final AccessTokenCodec tokens;
    private final Clock clock;
    private final DeviceTokenService devices;

    public SignupSessionIssuer(
            JdbcTemplate jdbc, AccessTokenCodec tokens, Clock clock, DeviceTokenService devices) {
        this.jdbc = jdbc;
        this.tokens = tokens;
        this.clock = clock;
        this.devices = devices;
    }

    @Transactional
    public IssuedSession issue(long userId) {
        return issue(userId, null);
    }

    @Transactional
    public IssuedSession issue(long userId, String deviceToken) {
        Instant now = Instant.now(clock);
        byte[] bytes = new byte[48];
        RANDOM.nextBytes(bytes);
        String refreshToken = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Long deviceTokenId =
                deviceToken == null
                        ? null
                        : devices.registerForLogin(userId, deviceToken.strip(), "web");
        Long sessionId =
                jdbc.queryForObject(
                        """
INSERT INTO refresh_sessions(user_id,device_token_id,refresh_token_hash,expires_at,created_at)
VALUES(?,?,?,?,?) RETURNING id
""",
                        Long.class,
                        userId,
                        deviceTokenId,
                        tokens.refreshTokenHash(refreshToken),
                        java.sql.Timestamp.from(now.plus(REFRESH_LIFETIME)),
                        java.sql.Timestamp.from(now));
        return new IssuedSession(
                tokens.issue(userId, sessionId, now), refreshToken, ACCESS_TOKEN_SECONDS);
    }

    public record IssuedSession(String accessToken, String refreshToken, long expiresIn) {}
}
