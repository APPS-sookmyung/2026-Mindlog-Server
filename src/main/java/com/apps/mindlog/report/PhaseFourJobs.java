package com.apps.mindlog.report;

import com.apps.mindlog.global.config.SchedulerConfig;
import com.apps.mindlog.global.config.TimeConfig;
import com.apps.mindlog.global.monitoring.OperationsReporter;
import com.apps.mindlog.notification.push.PushDeliveryService;
import com.apps.mindlog.notification.service.NotificationService;

import org.jobrunr.jobs.annotations.Job;
import org.jobrunr.scheduling.JobScheduler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;

@Component
public class PhaseFourJobs {
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final NotificationService notifications;
    private final PushDeliveryService pushes;
    private final ReportBatchService reports;
    private final OperationsReporter errors;
    private final boolean enabled;

    public PhaseFourJobs(
            JdbcTemplate jdbc,
            Clock clock,
            NotificationService notifications,
            PushDeliveryService pushes,
            ReportBatchService reports,
            OperationsReporter errors,
            @Value("${mindlog.phase4.scheduling-enabled:false}") boolean enabled) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.notifications = notifications;
        this.pushes = pushes;
        this.reports = reports;
        this.errors = errors;
        this.enabled = enabled;
    }

    @Job(name = "After reminder candidates and push", retries = 0)
    public void reminders() {
        if (!enabled) return;
        forUsers(
                id -> {
                    notifications.refreshCandidates(id);
                    pushes.reserve(id);
                },
                "after_reminders");
        pushes.drain();
    }

    @Job(name = "Daily report snapshots", retries = 0)
    public void daily() {
        if (!enabled) return;
        LocalDate date = LocalDate.now(clock.withZone(TimeConfig.SEOUL));
        forUsers(id -> reports.runForUser(id, date), "daily_reports");
    }

    private void forUsers(java.util.function.LongConsumer action, String job) {
        long last = 0;
        while (true) {
            var ids =
                    jdbc.queryForList(
                            "SELECT id FROM users WHERE id>? AND account_status='active' AND"
                                + " onboarding_completed ORDER BY id LIMIT 100",
                            Long.class,
                            last);
            if (ids.isEmpty()) return;
            for (long id : ids) {
                try {
                    action.accept(id);
                } catch (RuntimeException failure) {
                    errors.failure(
                            id, job, LocalDate.now(clock.withZone(TimeConfig.SEOUL)), "JOB_FAILED");
                }
            }
            last = ids.getLast();
        }
    }

    @Component
    public static class Registration {
        private final JobScheduler scheduler;
        private final PhaseFourJobs jobs;

        public Registration(JobScheduler scheduler, PhaseFourJobs jobs) {
            this.scheduler = scheduler;
            this.jobs = jobs;
        }

        @EventListener(ApplicationReadyEvent.class)
        public void register() {
            if (!jobs.enabled) {
                scheduler.deleteRecurringJob("mindlog-after-reminders");
                scheduler.deleteRecurringJob("mindlog-daily-reports");
                return;
            }
            scheduler.scheduleRecurrently(
                    "mindlog-after-reminders", "* * * * *", TimeConfig.SEOUL, jobs::reminders);
            scheduler.scheduleRecurrently(
                    "mindlog-daily-reports",
                    SchedulerConfig.DAILY_CRON,
                    TimeConfig.SEOUL,
                    jobs::daily);
        }
    }
}
