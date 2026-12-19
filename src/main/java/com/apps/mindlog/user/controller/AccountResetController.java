package com.apps.mindlog.user.controller;

import com.apps.mindlog.global.idempotency.IdempotencyRecord;
import com.apps.mindlog.user.service.AccountResetService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/users/me/reset", version = "1")
public class AccountResetController {
    private final AccountResetService resets;

    public AccountResetController(AccountResetService resets) { this.resets = resets; }

    @PostMapping
    public ResponseEntity<String> reset(HttpServletRequest request) {
        IdempotencyRecord result = resets.reset(request);
        return ResponseEntity.status(result.status())
                .header(HttpHeaders.CONTENT_TYPE, result.headers().get(HttpHeaders.CONTENT_TYPE))
                .body(result.body());
    }
}
