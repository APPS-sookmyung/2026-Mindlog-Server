package com.apps.mindlog.auth.controller;

import com.apps.mindlog.auth.dto.GoogleLoginRequest;
import com.apps.mindlog.auth.dto.GoogleLoginResponse;
import com.apps.mindlog.auth.service.GoogleLoginService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/auth/sessions", version = "1")
public class GoogleLoginController {
    private final GoogleLoginService logins;
    public GoogleLoginController(GoogleLoginService logins) { this.logins = logins; }
    @PostMapping
    public ResponseEntity<GoogleLoginResponse> login(@Valid @RequestBody GoogleLoginRequest request) {
        return ResponseEntity.ok(logins.login(request));
    }
}
