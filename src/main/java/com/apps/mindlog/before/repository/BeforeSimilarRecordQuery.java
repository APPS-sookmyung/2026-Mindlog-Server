package com.apps.mindlog.before.repository;

import com.apps.mindlog.before.dto.response.BeforeRebuttalResponse;
import java.sql.Date;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class BeforeSimilarRecordQuery {
    private final JdbcTemplate jdbc;
    public BeforeSimilarRecordQuery(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public List<BeforeRebuttalResponse.SimilarRecord> findFinalized(long userId, long situationTypeId) {
        return jdbc.query("""
                select b.id, b.scheduled_at, s.name as situation_name,
                       b.expected_score, a.actual_score
                from before_logs b
                join situation_types s on s.id = b.situation_type_id
                join after_logs a on a.before_log_id = b.id and a.record_status = 'FINALIZED'
                where b.user_id = ? and b.situation_type_id = ?
                order by a.finalized_at desc, a.id desc
                limit 5
                """, (rs, row) -> new BeforeRebuttalResponse.SimilarRecord(
                        rs.getLong("id"), rs.getDate("scheduled_at").toLocalDate(),
                        rs.getString("situation_name"), rs.getInt("expected_score"), rs.getInt("actual_score")),
                userId, situationTypeId);
    }

    public List<com.apps.mindlog.before.dto.response.BeforeLogDetailResponse.SimilarRecord>
            findStoredFinalized(long ownerId, long beforeLogId) {
        return jdbc.query("""
                select b.id, b.scheduled_at, s.name as situation_name, b.expected_score, a.actual_score
                from bf_ai_feedbacks f
                cross join lateral jsonb_array_elements_text(COALESCE(f.similar_record_ids, '[]'::jsonb))
                    with ordinality saved(id, position)
                join before_logs b on b.id = saved.id::bigint and b.user_id = ?
                join situation_types s on s.id = b.situation_type_id
                join after_logs a on a.before_log_id = b.id and a.record_status = 'FINALIZED'
                where f.before_log_id = ?
                order by saved.position
                """, (rs, row) -> new com.apps.mindlog.before.dto.response.BeforeLogDetailResponse.SimilarRecord(
                        rs.getLong("id"), rs.getDate("scheduled_at").toLocalDate(), rs.getString("situation_name"),
                        rs.getInt("expected_score"), rs.getInt("actual_score")), ownerId, beforeLogId);
    }
}
