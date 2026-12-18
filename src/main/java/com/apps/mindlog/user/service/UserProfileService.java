package com.apps.mindlog.user.service;

import com.apps.mindlog.global.config.TimeConfig;
import com.apps.mindlog.global.error.ErrorType;
import com.apps.mindlog.global.error.exception.ApiException;
import com.apps.mindlog.global.security.AccountAccess;
import com.apps.mindlog.global.validation.VisibleText;
import com.apps.mindlog.reference.entity.EmotionCharacter;
import com.apps.mindlog.reference.repository.EmotionCharacterRepository;
import com.apps.mindlog.user.dto.UpdateProfileRequest;
import com.apps.mindlog.user.dto.UserProfileResponse;
import com.apps.mindlog.user.entity.User;
import com.apps.mindlog.user.repository.UserRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class UserProfileService {
    private final AccountAccess accounts;
    private final UserRepository users;
    private final EmotionCharacterRepository characters;
    private final Clock clock;

    public UserProfileService(AccountAccess accounts, UserRepository users, EmotionCharacterRepository characters, Clock clock) {
        this.accounts = accounts;
        this.users = users;
        this.characters = characters;
        this.clock = clock;
    }

    public UserProfileResponse me() {
        long id = accounts.current().id();
        User user = users.findProfileById(id).orElseThrow(() -> new ApiException(ErrorType.RESOURCE_NOT_FOUND));
        user.setLoginProvider(users.existsGoogleAccount(id) ? "google" : "email");
        return UserProfileResponse.from(user);
    }

    @Transactional
    public ProfileUpdateResponse updateProfile(UpdateProfileRequest request) {
        Long id = accounts.current().id();
        User user = users.findForOnboardingUpdate(id)
                .orElseThrow(() -> new ApiException(ErrorType.INVALID_TOKEN));
        String nickname = request.nickname() == null ? user.getNickname() : request.nickname().strip();
        EmotionCharacter character = request.representativeCharacterId() == null
                ? user.getRepresentativeCharacter()
                : characters.findById(request.representativeCharacterId())
                        .filter(EmotionCharacter::isActive)
                        .orElseThrow(() -> new ApiException(ErrorType.VALIDATION_ERROR, "representativeCharacterId must be active"));
        if ((request.gender() == null) != (request.birthYear() == null))
            throw new ApiException(ErrorType.VALIDATION_ERROR, "gender and birthYear must be provided together");
        String gender = request.gender() == null ? user.getGender() : request.gender();
        Integer birthYear = request.birthYear() == null ? user.getBirthYear() : request.birthYear();
        if (birthYear != null) {
            int currentYear = LocalDate.now(clock.withZone(TimeConfig.SEOUL)).getYear();
            if (birthYear > currentYear || currentYear - birthYear < 14)
                throw new ApiException(ErrorType.VALIDATION_ERROR, "birthYear must represent an age of at least 14");
        }
        if (request.nickname() != null && (VisibleText.length(nickname) < 1 || VisibleText.length(nickname) > 20
                || nickname.indexOf('\n') >= 0 || nickname.indexOf('\r') >= 0))
            throw new ApiException(ErrorType.VALIDATION_ERROR, "nickname must contain 1 to 20 characters without line breaks");

        boolean changed = !Objects.equals(nickname, user.getNickname())
                || !Objects.equals(character.getId(), user.getRepresentativeCharacter().getId());
        changed = changed || !Objects.equals(gender, user.getGender()) || !Objects.equals(birthYear, user.getBirthYear());
        if (changed) {
            user.updateProfile(nickname, character, gender, birthYear);
            user.touch(OffsetDateTime.now(clock).toInstant());
        }
        return new ProfileUpdateResponse(user.getNickname(),
                new UserProfileResponse.CharacterSummary(character.getId(), character.getCode(), character.getName()),
                user.getGender(), user.getBirthYear(),
                user.getUpdatedAt().atZone(TimeConfig.SEOUL).toOffsetDateTime());
    }

    public record ProfileUpdateResponse(String nickname, UserProfileResponse.CharacterSummary representativeCharacter,
            String gender, Integer birthYear, OffsetDateTime updatedAt) { }
}
