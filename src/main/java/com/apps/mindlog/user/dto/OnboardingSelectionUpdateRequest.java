package com.apps.mindlog.user.dto;

import java.util.List;

public record OnboardingSelectionUpdateRequest(List<Long> situationTypeIds, List<Long> bodySymptomIds) { }
