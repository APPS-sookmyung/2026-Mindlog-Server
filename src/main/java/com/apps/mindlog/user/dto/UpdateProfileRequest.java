package com.apps.mindlog.user.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import com.apps.mindlog.global.validation.VisibleLength;

public record UpdateProfileRequest(
        @VisibleLength(min = 1, max = 20) @Pattern(regexp = "[^\\r\\n]+") String nickname,
        Long representativeCharacterId,
        @Pattern(regexp = "female|male") String gender,
        @Min(1900) @Max(9999) Integer birthYear) { }
