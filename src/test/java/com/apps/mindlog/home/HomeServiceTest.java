package com.apps.mindlog.home;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.apps.mindlog.global.security.AccountAccess;
import com.apps.mindlog.home.dto.HomeResponse;
import com.apps.mindlog.home.service.HomeSectionReader;
import com.apps.mindlog.home.service.HomeService;
import com.apps.mindlog.notification.service.NotificationService;

import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.List;

class HomeServiceTest {
    @Test
    void aFailedSectionRemainsNullWithoutLosingOtherSectionsOrPretendingThereAreNoRecords() {
        var accounts = mock(AccountAccess.class);
        var sections = mock(HomeSectionReader.class);
        when(accounts.current()).thenReturn(new AccountAccess.Account(1, 0, true, "예선"));
        when(sections.profile(1, "morning"))
                .thenThrow(new IllegalStateException("database failure"));
        when(sections.recentRecords(1))
                .thenReturn(
                        List.of(
                                new HomeResponse.RecentRecord(
                                        1,
                                        null,
                                        "IN_PROGRESS",
                                        "기록",
                                        "발표",
                                        LocalDate.of(2026, 11, 30),
                                        60,
                                        null)));
        when(sections.notificationCard(1)).thenReturn(new NotificationService.Active(null, null));
        when(sections.hasUnread(1)).thenReturn(true);
        var result =
                new HomeService(
                                accounts,
                                sections,
                                Clock.fixed(Instant.parse("2026-11-30T00:00:00Z"), ZoneOffset.UTC))
                        .getHome();
        assertThat(result.failedSections()).containsExactly("profile");
        assertThat(result.greeting()).isNull();
        assertThat(result.recentRecords()).hasSize(1);
        assertThat(result.hasUnread()).isTrue();
        verify(sections).weeklySummary(1);
    }
}
