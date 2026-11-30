package com.apps.mindlog.before.service;

import com.apps.mindlog.after.port.BeforeAccess;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.Optional;

/** Owned Before snapshots shared with After; locks stay account -> Before -> After. */
@Component
public class BeforeSnapshotAdapter implements BeforeAccess {
    private final JdbcTemplate jdbc;

    public BeforeSnapshotAdapter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Snapshot> findOwned(long id, long userId) {
        return read(id, userId, false);
    }

    public Optional<Snapshot> lockOwned(long id, long userId) {
        return read(id, userId, true);
    }

    private Optional<Snapshot> read(long id, long userId, boolean lock) {
        return jdbc
                .query(
                        """
SELECT b.*,s.name situation_name FROM before_logs b JOIN situation_types s ON s.id=b.situation_type_id
WHERE b.id=? AND b.user_id=?
"""
                                + (lock ? " FOR UPDATE OF b" : ""),
                        (rs, row) ->
                                new Snapshot(
                                        rs.getLong("id"),
                                        rs.getLong("user_id"),
                                        rs.getLong("situation_type_id"),
                                        rs.getString("situation_name"),
                                        rs.getObject("scheduled_at", LocalDate.class),
                                        rs.getInt("expected_score"),
                                        rs.getString("worst_scenario"),
                                        rs.getString("title"),
                                        rs.getString("description")),
                        id,
                        userId)
                .stream()
                .findFirst();
    }
}
