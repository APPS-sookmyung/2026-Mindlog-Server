package com.apps.mindlog.user.controller;

import com.apps.mindlog.user.dto.UpdateProfileRequest;
import com.apps.mindlog.user.dto.UserProfileResponse;
import com.apps.mindlog.user.dto.OnboardingRequest;
import com.apps.mindlog.user.dto.OnboardingSelectionUpdateRequest;
import com.apps.mindlog.user.dto.OnboardingResponse;
import com.apps.mindlog.user.dto.UserSettingsResponse;
import com.apps.mindlog.user.service.OnboardingService;
import com.apps.mindlog.user.service.UserProfileService;
import com.apps.mindlog.user.service.UserSettingsService;
import jakarta.validation.Validator;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/users/me", version = "1")
public class UserController {
    private final UserProfileService profiles;
    private final ObjectMapper objectMapper;
    private final Validator validator;
    private final OnboardingService onboarding;
    private final UserSettingsService settings;

    public UserController(UserProfileService profiles, ObjectMapper objectMapper, Validator validator,
            OnboardingService onboarding, UserSettingsService settings) {
        this.profiles = profiles;
        this.objectMapper = objectMapper;
        this.validator = validator;
        this.onboarding = onboarding;
        this.settings = settings;
    }

    @GetMapping
    public UserProfileResponse me() { return profiles.me(); }

    @PatchMapping("/settings")
    public UserSettingsResponse updateSettings(@RequestBody JsonNode body) {
        if (body == null || !body.isObject()) throw invalidSettings();
        if (!body.has("weeklyReportStartDay")) return settings.updateWeeklyReportStartDay(null);
        JsonNode weekStartDay = body.get("weeklyReportStartDay");
        if (weekStartDay == null || !weekStartDay.isTextual()) throw invalidSettings();
        return settings.updateWeeklyReportStartDay(weekStartDay.asText());
    }

    private static com.apps.mindlog.global.error.exception.ApiException invalidSettings() {
        return new com.apps.mindlog.global.error.exception.ApiException(
                com.apps.mindlog.global.error.ErrorType.VALIDATION_ERROR, "Invalid settings fields");
    }

    @PutMapping("/onboarding")
    public OnboardingResponse completeOnboarding(@RequestBody JsonNode body) {
        return onboarding.complete(parseOnboardingRequest(body));
    }

    @PatchMapping("/onboarding")
    public OnboardingResponse updateOnboardingSelections(@RequestBody JsonNode body) {
        return onboarding.updateSelections(parseOnboardingSelectionUpdateRequest(body));
    }

    private OnboardingSelectionUpdateRequest parseOnboardingSelectionUpdateRequest(JsonNode body) {
        if (body == null || !body.isObject() || body.isEmpty() || body.size() > 2
                || (body.has("situationTypeIds") && !body.get("situationTypeIds").isArray())
                || (body.has("bodySymptomIds") && !body.get("bodySymptomIds").isArray())
                || (!body.has("situationTypeIds") && !body.has("bodySymptomIds"))
                || body.size() != (body.has("situationTypeIds") ? 1 : 0)
                        + (body.has("bodySymptomIds") ? 1 : 0))
            throw invalidOnboarding();
        if (body.has("situationTypeIds"))
            for (var id : body.get("situationTypeIds"))
                if (!id.isIntegralNumber() || !id.canConvertToLong()) throw invalidOnboarding();
        if (body.has("bodySymptomIds"))
            for (var id : body.get("bodySymptomIds"))
                if (!id.isIntegralNumber() || !id.canConvertToLong()) throw invalidOnboarding();
        return objectMapper.treeToValue(body, OnboardingSelectionUpdateRequest.class);
    }

    private OnboardingRequest parseOnboardingRequest(JsonNode body) {
        if (body == null || !body.isObject()) throw invalidOnboarding();
        if (!body.has("currentEmotionCode") && !body.has("baselineDiscomfortScore")
                && !body.has("situationTypeIds") && !body.has("bodySymptomIds")) return null;
        if (!body.has("currentEmotionCode") || !body.get("currentEmotionCode").isTextual()
                || !body.has("baselineDiscomfortScore") || !body.get("baselineDiscomfortScore").isIntegralNumber()
                || !body.get("baselineDiscomfortScore").canConvertToInt()
                || !body.has("situationTypeIds") || !body.get("situationTypeIds").isArray()
                || !body.has("bodySymptomIds") || !body.get("bodySymptomIds").isArray()) throw invalidOnboarding();
        for (var id : body.get("situationTypeIds"))
            if (!id.isIntegralNumber() || !id.canConvertToLong()) throw invalidOnboarding();
        for (var id : body.get("bodySymptomIds"))
            if (!id.isIntegralNumber() || !id.canConvertToLong()) throw invalidOnboarding();
        return objectMapper.treeToValue(body, OnboardingRequest.class);
    }

    private static com.apps.mindlog.global.error.exception.ApiException invalidOnboarding() {
        return new com.apps.mindlog.global.error.exception.ApiException(
                com.apps.mindlog.global.error.ErrorType.VALIDATION_ERROR, "Invalid onboarding fields");
    }

    @PatchMapping("/profile")
    public UserProfileService.ProfileUpdateResponse updateProfile(@RequestBody JsonNode body) {
        if (!body.isObject() || (!body.has("nickname") && !body.has("representativeCharacterId")
                && !body.has("gender") && !body.has("birthYear")))
            throw new com.apps.mindlog.global.error.exception.ApiException(
                    com.apps.mindlog.global.error.ErrorType.VALIDATION_ERROR, "At least one profile field is required");
        if (body.has("nickname") && body.get("nickname").isNull())
            throw new com.apps.mindlog.global.error.exception.ApiException(
                    com.apps.mindlog.global.error.ErrorType.VALIDATION_ERROR, "nickname cannot be null");
        if (body.has("representativeCharacterId") && body.get("representativeCharacterId").isNull())
            throw new com.apps.mindlog.global.error.exception.ApiException(
                    com.apps.mindlog.global.error.ErrorType.VALIDATION_ERROR, "representativeCharacterId cannot be null");
        if ((body.has("gender") && body.get("gender").isNull())
                || (body.has("birthYear") && body.get("birthYear").isNull()))
            throw new com.apps.mindlog.global.error.exception.ApiException(
                    com.apps.mindlog.global.error.ErrorType.VALIDATION_ERROR, "gender and birthYear cannot be null");
        if (body.has("nickname") && !body.get("nickname").isTextual())
            throw new com.apps.mindlog.global.error.exception.ApiException(
                    com.apps.mindlog.global.error.ErrorType.VALIDATION_ERROR, "nickname must be a string");
        if (body.has("representativeCharacterId") && !body.get("representativeCharacterId").canConvertToLong())
            throw new com.apps.mindlog.global.error.exception.ApiException(
                    com.apps.mindlog.global.error.ErrorType.VALIDATION_ERROR, "representativeCharacterId must be an integer");
        if (body.has("gender") && !body.get("gender").isTextual())
            throw new com.apps.mindlog.global.error.exception.ApiException(
                    com.apps.mindlog.global.error.ErrorType.VALIDATION_ERROR, "gender must be a string");
        if (body.has("birthYear") && (!body.get("birthYear").isIntegralNumber() || !body.get("birthYear").canConvertToInt()))
            throw new com.apps.mindlog.global.error.exception.ApiException(
                    com.apps.mindlog.global.error.ErrorType.VALIDATION_ERROR, "birthYear must be an integer");
        UpdateProfileRequest request = objectMapper.treeToValue(body, UpdateProfileRequest.class);
        var violations = validator.validate(request);
        if (!violations.isEmpty())
            throw new com.apps.mindlog.global.error.exception.ApiException(
                    com.apps.mindlog.global.error.ErrorType.VALIDATION_ERROR, "Profile fields are invalid");
        return profiles.updateProfile(request);
    }
}
