package com.apps.mindlog.notification.controller;

import com.apps.mindlog.global.security.AccessTokenCodec;
import com.apps.mindlog.global.security.AccountAccess;
import com.apps.mindlog.notification.service.DeviceTokenService;
import com.apps.mindlog.notification.service.NotificationSettingsService;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Clock;
import java.util.Map;

@RestController
@RequestMapping(path = "/api/notifications", version = "1")
@SecurityRequirement(name = "bearerAuth")
public class NotificationSettingsController {
    private final AccountAccess accounts;
    private final NotificationSettingsService settings;
    private final DeviceTokenService devices;
    private final AccessTokenCodec tokens;
    private final Clock clock;

    public NotificationSettingsController(
            AccountAccess accounts,
            NotificationSettingsService settings,
            DeviceTokenService devices,
            AccessTokenCodec tokens,
            Clock clock) {
        this.accounts = accounts;
        this.settings = settings;
        this.devices = devices;
        this.tokens = tokens;
        this.clock = clock;
    }

    public record Register(
            @NotBlank @Size(max = 4096) String deviceToken,
            @NotBlank @Pattern(regexp = "ios|android|web") String platform) {}

    public record Delete(@NotBlank @Size(max = 4096) String deviceToken) {}

    @GetMapping("/settings")
    public NotificationSettingsService.Settings get() {
        return settings.get(accounts.current().id());
    }

    @PatchMapping("/settings")
    public NotificationSettingsService.Settings update(@RequestBody Map<String, Object> input) {
        return settings.update(accounts.current().id(), input);
    }

    @PutMapping("/device-tokens")
    public DeviceTokenService.Registered register(
            @Valid @RequestBody Register input,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        var verified = tokens.verify(authorization.substring(7), clock);
        return devices.register(
                accounts.current().id(),
                verified.sessionId(),
                input.deviceToken(),
                input.platform());
    }

    @DeleteMapping("/device-tokens")
    public ResponseEntity<Void> delete(@Valid @RequestBody Delete input) {
        devices.delete(accounts.current().id(), input.deviceToken());
        return ResponseEntity.noContent().build();
    }
}
