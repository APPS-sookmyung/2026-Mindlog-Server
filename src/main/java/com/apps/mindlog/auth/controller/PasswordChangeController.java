package com.apps.mindlog.auth.controller;

import com.apps.mindlog.auth.dto.PasswordChangeRequest;
import com.apps.mindlog.auth.service.PasswordChangeService;
import com.apps.mindlog.global.security.AccessTokenCodec;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/users/me/password", version = "1")
public class PasswordChangeController {
    private final PasswordChangeService passwords;
    private final AccessTokenCodec tokens;
    private final java.time.Clock clock;

    public PasswordChangeController(PasswordChangeService passwords, AccessTokenCodec tokens, java.time.Clock clock) {
        this.passwords = passwords;
        this.tokens = tokens;
        this.clock = clock;
    }

    @PutMapping
    public ResponseEntity<Void> change(@RequestHeader(HttpHeaders.AUTHORIZATION) String authorization,
            @Valid @RequestBody PasswordChangeRequest request, HttpServletRequest servletRequest) {
        var verified = tokens.verify(authorization.substring(7), clock);
        var result = passwords.change(verified.userId(), verified.sessionId(), request, servletRequest);
        return ResponseEntity.status(result.status()).headers(headers -> result.headers().forEach(headers::set)).build();
    }
}
