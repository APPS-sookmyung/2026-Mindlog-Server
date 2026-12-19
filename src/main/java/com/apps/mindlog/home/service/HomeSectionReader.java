package com.apps.mindlog.home.service;

import com.apps.mindlog.home.dto.HomeResponse;
import com.apps.mindlog.notification.service.NotificationService;
import com.apps.mindlog.report.ReportQueries;
import com.apps.mindlog.report.WeeklySummaryCalculator;
import com.apps.mindlog.user.dto.UserProfileResponse;
import com.apps.mindlog.user.repository.UserRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** Independent section transactions preserve the remaining home sections on a query failure. */
@Service
@Transactional(
        readOnly = true,
        propagation = Propagation.REQUIRES_NEW,
        isolation = Isolation.REPEATABLE_READ)
public class HomeSectionReader {
    private final UserRepository users;
    private final ReportQueries reports;
    private final WeeklySummaryCalculator weekly;
    private final NotificationService notifications;

    public HomeSectionReader(
            UserRepository users,
            ReportQueries reports,
            WeeklySummaryCalculator weekly,
            NotificationService notifications) {
        this.users = users;
        this.reports = reports;
        this.weekly = weekly;
        this.notifications = notifications;
    }

    public ProfileSection profile(long userId, String timeOfDay) {
        var user = users.findProfileById(userId).orElseThrow();
        var character = user.getRepresentativeCharacter();
        return new ProfileSection(
                new HomeResponse.Greeting(timeOfDay, user.getNickname()),
                new UserProfileResponse.CharacterSummary(
                        character.getId(), character.getCode(), character.getName()));
    }

    public List<HomeResponse.RecentRecord> recentRecords(long userId) {
        return reports.history(userId, null, null, null, 0, 3).content().stream()
                .map(
                        row ->
                                new HomeResponse.RecentRecord(
                                        row.beforeLogId(),
                                        row.afterLogId(),
                                        row.recordStatus(),
                                        row.title(),
                                        row.situationTypeName(),
                                        row.date(),
                                        row.expectedScore(),
                                        row.actualScore()))
                .toList();
    }

    public WeeklySummaryCalculator.Summary weeklySummary(long userId) {
        return weekly.calculate(userId);
    }

    public NotificationService.Active notificationCard(long userId) {
        return notifications.active(userId);
    }

    public boolean hasUnread(long userId) {
        return notifications.unread(userId).hasUnread();
    }

    public record ProfileSection(
            HomeResponse.Greeting greeting, UserProfileResponse.CharacterSummary character) {}
}
