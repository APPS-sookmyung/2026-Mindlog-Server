package com.apps.mindlog.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record PasswordChangeRequest(
        @NotBlank @Size(max = 20) String currentPassword,
        @NotBlank @Size(min = 8, max = 20)
                @Pattern(regexp = "(?=.*[A-Za-z])(?=.*[0-9])(?=.*[~!@#$%^&*()_?\\-])[A-Za-z0-9~!@#$%^&*()_?\\-]+")
                String newPassword,
        @NotBlank @Size(min = 8, max = 20) String newPasswordConfirm) { }
