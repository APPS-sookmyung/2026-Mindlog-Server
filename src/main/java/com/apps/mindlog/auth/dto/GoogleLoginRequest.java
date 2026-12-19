package com.apps.mindlog.auth.dto;

import jakarta.validation.constraints.NotBlank;

public record GoogleLoginRequest(@NotBlank String provider, @NotBlank String idToken,
        @NotBlank String deviceToken) { }
