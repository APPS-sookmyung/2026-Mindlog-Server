package com.apps.mindlog.ai.before;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record BeforeRebuttalResult(
        @NotBlank String feedbackContent,
        @NotNull Boolean hasSimilarRecords,
        @Size(max = 240) String similarRecordsComment) {}
