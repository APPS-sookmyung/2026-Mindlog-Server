package com.apps.mindlog.before.dto.request;

import com.apps.mindlog.global.validation.VisibleLength;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.LocalDate;

public record BeforeRebuttalRequest(
        @NotNull @Positive Long situationTypeId,
        LocalDate scheduledAt,
        @NotNull @Min(0) @Max(100) Integer expectedScore,
        @NotNull @VisibleLength(min = 1, max = 300) String worstScenario,
        @NotNull @Positive Long inputVersion) {
    @JsonAnySetter public void rejectUnknown(String field, Object value) {
        throw new IllegalArgumentException("Unsupported request field");
    }
}
