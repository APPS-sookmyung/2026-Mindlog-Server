package com.apps.mindlog.report;

import com.apps.mindlog.global.config.TimeConfig;
import com.apps.mindlog.global.error.ErrorType;
import com.apps.mindlog.global.error.exception.ApiException;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class ReportQueries {
    private final JdbcTemplate jdbc;
    private final StreakCalculator streak;

    public ReportQueries(JdbcTemplate jdbc, StreakCalculator streak) {
        this.jdbc = jdbc;
        this.streak = streak;
    }

    public record Page(int size, int number, long totalElements, long totalPages) {
        public static Page of(int size, int number, long total) {
            return new Page(size, number, total, (total + size - 1) / size);
        }
    }

    public record Day(LocalDate date, boolean hasBeforeLog, boolean hasAfterLog) {}

    public record Calendar(String month, List<Day> days, StreakCalculator.Streak streak) {}

    public record Entry(
            long beforeLogId,
            Long afterLogId,
            String recordStatus,
            String title,
            String description,
            LocalDate date,
            long situationTypeId,
            String situationTypeName,
            int expectedScore,
            Integer actualScore,
            boolean hasFinalDiary,
            String topDistortionTagName) {}

    public record History(List<Entry> content, long totalRecordCount, Page page) {}

    public record Event(
            String recordType,
            long beforeLogId,
            Long afterLogId,
            String recordStatus,
            String situationTypeName,
            String title,
            String description,
            OffsetDateTime occurredAt) {}

    public record Daily(LocalDate date, List<Event> records) {}

    public Calendar calendar(long userId, YearMonth month) {
        var first = month.atDay(1);
        var end = month.plusMonths(1).atDay(1);
        var events =
                jdbc.query(
                        """
SELECT (occurred_at AT TIME ZONE 'Asia/Seoul')::date record_day,
       bool_or(kind='BEFORE') has_before,bool_or(kind='AFTER') has_after
FROM (
  SELECT created_at occurred_at,'BEFORE' kind FROM before_logs WHERE user_id=? AND created_at>=? AND created_at<?
  UNION ALL
  SELECT a.finalized_at,'AFTER' FROM after_logs a JOIN before_logs b ON b.id=a.before_log_id
  WHERE b.user_id=? AND a.record_status='FINALIZED' AND a.finalized_at>=? AND a.finalized_at<?
) events GROUP BY record_day ORDER BY record_day
""",
                        (rs, n) ->
                                new Day(
                                        rs.getObject(1, LocalDate.class),
                                        rs.getBoolean(2),
                                        rs.getBoolean(3)),
                        userId,
                        midnight(first),
                        midnight(end),
                        userId,
                        midnight(first),
                        midnight(end));
        return new Calendar(month.toString(), events, streak.calculate(userId));
    }

    private static final String BASE =
            """
SELECT b.id before_id,a.id after_id,COALESCE(a.record_status,'IN_PROGRESS') status,
       b.title,COALESCE(b.description,split_part(replace(b.worst_scenario,E'\\r\\n',E'\\n'),E'\\n',1)) description,
       b.created_at,b.situation_type_id,s.name situation_name,b.expected_score,
       CASE WHEN a.record_status='FINALIZED' THEN a.actual_score END actual_score,
       COALESCE(a.record_status='FINALIZED',false) finalized,
       (SELECT t.name FROM after_distortions d JOIN distortion_tags t ON t.id=d.distortion_tag_id
        WHERE d.after_log_id=a.id AND t.active GROUP BY t.id,t.name,t.display_order
        ORDER BY count(*) DESC,t.display_order,t.id LIMIT 1) top_tag
FROM before_logs b JOIN situation_types s ON s.id=b.situation_type_id
LEFT JOIN after_logs a ON a.before_log_id=b.id
""";

    public History history(
            long userId,
            LocalDate from,
            LocalDate to,
            Long situation,
            int page,
            int requestedSize) {
        int size = size(page, requestedSize);
        validateDate(from);
        validateDate(to);
        if (from != null && to != null && from.isAfter(to)) throw invalid();
        if (situation != null
                && !Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                "SELECT EXISTS(SELECT 1 FROM situation_types WHERE id=?)",
                                Boolean.class,
                                situation))) throw invalid();
        var args = new ArrayList<Object>();
        args.add(userId);
        String where = " WHERE b.user_id=?";
        if (from != null) {
            where += " AND b.created_at>=?";
            args.add(midnight(from));
        }
        if (to != null) {
            where += " AND b.created_at<?";
            args.add(midnight(to.plusDays(1)));
        }
        if (situation != null) {
            where += " AND b.situation_type_id=?";
            args.add(situation);
        }
        long filtered =
                jdbc.queryForObject(
                        "SELECT count(*) FROM before_logs b" + where, Long.class, args.toArray());
        long total =
                jdbc.queryForObject(
                        "SELECT count(*) FROM before_logs WHERE user_id=?", Long.class, userId);
        args.add(size);
        args.add((long) page * size);
        var rows =
                jdbc.query(
                        BASE + where + " ORDER BY b.created_at DESC,b.id DESC LIMIT ? OFFSET ?",
                        (rs, n) -> entry(rs),
                        args.toArray());
        return new History(rows, total, Page.of(size, page, filtered));
    }

    public Daily daily(long userId, LocalDate date) {
        validateDate(date);
        var records =
                jdbc.query(
                        """
SELECT event.kind,b.id before_id,a.id after_id,COALESCE(a.record_status,'IN_PROGRESS') status,
  s.name situation_name,b.title,
  COALESCE(b.description,split_part(replace(b.worst_scenario,E'\\r\\n',E'\\n'),E'\\n',1)) description,event.occurred_at
FROM before_logs b JOIN situation_types s ON s.id=b.situation_type_id
LEFT JOIN after_logs a ON a.before_log_id=b.id
CROSS JOIN LATERAL (
  SELECT 'BEFORE' kind,b.created_at occurred_at
  UNION ALL SELECT 'AFTER',a.finalized_at WHERE a.record_status='FINALIZED'
) event
WHERE b.user_id=? AND event.occurred_at>=? AND event.occurred_at<?
ORDER BY event.occurred_at DESC,b.id DESC,event.kind
""",
                        (rs, n) ->
                                new Event(
                                        rs.getString("kind"),
                                        rs.getLong("before_id"),
                                        rs.getObject("after_id", Long.class),
                                        rs.getString("status"),
                                        rs.getString("situation_name"),
                                        rs.getString("title"),
                                        rs.getString("description"),
                                        at(rs.getTimestamp("occurred_at"))),
                        userId,
                        midnight(date),
                        midnight(date.plusDays(1)));
        return new Daily(date, records);
    }

    private static Entry entry(ResultSet rs) throws SQLException {
        return new Entry(
                rs.getLong("before_id"),
                rs.getObject("after_id", Long.class),
                rs.getString("status"),
                rs.getString("title"),
                rs.getString("description"),
                at(rs.getTimestamp("created_at")).toLocalDate(),
                rs.getLong("situation_type_id"),
                rs.getString("situation_name"),
                rs.getInt("expected_score"),
                rs.getObject("actual_score", Integer.class),
                rs.getBoolean("finalized"),
                rs.getString("top_tag"));
    }

    public static int size(int page, int size) {
        if (page < 0 || size < 1) throw invalid();
        return Math.min(100, size);
    }

    private static void validateDate(LocalDate value) {
        if (value != null && (value.getYear() < 1 || value.getYear() > 9999)) throw invalid();
    }

    public static Timestamp midnight(LocalDate date) {
        return Timestamp.from(date.atStartOfDay(TimeConfig.SEOUL).toInstant());
    }

    public static OffsetDateTime at(Timestamp value) {
        return value == null ? null : value.toInstant().atZone(TimeConfig.SEOUL).toOffsetDateTime();
    }

    private static ApiException invalid() {
        return new ApiException(ErrorType.VALIDATION_ERROR);
    }
}
