package com.apps.mindlog.report;

import com.apps.mindlog.global.config.TimeConfig;
import com.apps.mindlog.global.error.ErrorType;
import com.apps.mindlog.global.error.exception.ApiException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Read-only calculations for the statistics shown on the my-page profile card. */
@Service
public class MyPageStatsCalculator {
    private final JdbcTemplate jdbc;
    private final StreakCalculator streak;
    private final Clock clock;

    public MyPageStatsCalculator(JdbcTemplate jdbc, StreakCalculator streak, Clock clock) {
        this.jdbc = jdbc;
        this.streak = streak;
        this.clock = clock;
    }

    public record Stats(
            int daysSinceSignup,
            long beforeRecordCount,
            BigDecimal averageScoreGap,
            int consecutiveRecordDays) {}

    /** Read all figures without mutating history or activity data. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Stats calculate(long userId) {
        List<Totals> result = jdbc.query(
                """
                SELECT (created_at AT TIME ZONE 'Asia/Seoul')::date AS signup_date,
                       (SELECT count(*) FROM before_logs WHERE user_id = ?) AS before_count,
                       (SELECT avg(a.actual_score - b.expected_score)::numeric
                          FROM after_logs a
                          JOIN before_logs b ON b.id = a.before_log_id
                         WHERE b.user_id = ? AND a.record_status = 'FINALIZED') AS average_gap
                  FROM users
                 WHERE id = ? AND account_status <> 'deleting'
                """,
                (rs, row) -> new Totals(
                        rs.getObject("signup_date", LocalDate.class),
                        rs.getLong("before_count"),
                        rs.getBigDecimal("average_gap")),
                userId,
                userId,
                userId);
        if (result.isEmpty()) throw new ApiException(ErrorType.INVALID_TOKEN);
        Totals totals = result.getFirst();

        LocalDate today = LocalDate.now(clock.withZone(TimeConfig.SEOUL));
        int daysSinceSignup = Math.toIntExact(ChronoUnit.DAYS.between(totals.signupDate(), today) + 1);
        int currentStreak = streak.calculate(userId).current();
        return new Stats(daysSinceSignup, totals.beforeCount(), totals.averageGap(), currentStreak);
    }

    private record Totals(LocalDate signupDate, long beforeCount, BigDecimal averageGap) {}
}
