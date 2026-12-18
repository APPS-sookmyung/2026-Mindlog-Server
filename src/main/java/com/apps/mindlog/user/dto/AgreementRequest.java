package com.apps.mindlog.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record AgreementRequest(
        @NotBlank @Pattern(regexp = "terms|privacy|sensitive|marketing") String agreementType,
        @NotBlank String agreementVersion,
        @NotNull Boolean agreed) { }
