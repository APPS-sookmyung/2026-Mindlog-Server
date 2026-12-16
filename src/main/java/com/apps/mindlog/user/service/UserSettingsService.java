package com.apps.mindlog.user.service;

import com.apps.mindlog.global.error.ErrorType;
import com.apps.mindlog.global.error.exception.ApiException;
import com.apps.mindlog.global.security.AccountAccess;
import com.apps.mindlog.user.dto.UserSettingsResponse;
import com.apps.mindlog.user.repository.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserSettingsService {
    private static final Set<String> WEEK_START_DAYS = Set.of("sun", "mon");

    private final AccountAccess accounts;
    private final UserRepository users;
    private final Clock clock;

    public UserSettingsService(AccountAccess accounts, UserRepository users, Clock clock) {
        this.accounts = accounts;
        this.users = users;
        this.clock = clock;
    }

    @Transactional
    public UserSettingsResponse updateWeeklyReportStartDay(String weeklyReportStartDay) {
        if (weeklyReportStartDay != null && !WEEK_START_DAYS.contains(weeklyReportStartDay))
            throw new ApiException(ErrorType.VALIDATION_ERROR);

        var user = users.findForOnboardingUpdate(accounts.current().id())
                .orElseThrow(() -> new ApiException(ErrorType.INVALID_TOKEN));
        if (weeklyReportStartDay != null && !weeklyReportStartDay.equals(user.getWeeklyReportStartDay())) {
            user.updateWeeklyReportStartDay(weeklyReportStartDay, Instant.now(clock));
        }
        return new UserSettingsResponse(user.getWeeklyReportStartDay());
    }
}
