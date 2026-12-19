package com.apps.mindlog.auth.dto;

public record GoogleLoginResponse(String accessToken, String refreshToken, long expiresIn, boolean isNewUser) { }
