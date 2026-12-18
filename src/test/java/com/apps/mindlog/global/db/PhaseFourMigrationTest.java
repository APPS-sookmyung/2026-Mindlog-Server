package com.apps.mindlog.global.db;

import static org.assertj.core.api.Assertions.*;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class PhaseFourMigrationTest {
    @Container static final PostgreSQLContainer DB = new PostgreSQLContainer("postgres:16-alpine");

    @Test
    void mainV10UpgradesWithoutChangingOldChecksumsAndRetainsExistingRecords() {
        var ds = new DriverManagerDataSource(DB.getJdbcUrl(), DB.getUsername(), DB.getPassword());
        var jdbc = new JdbcTemplate(ds);
        Flyway.configure().dataSource(ds).target("10").load().migrate();
        jdbc.update(
                """
INSERT INTO users(id,email,nickname,representative_character_id,gender,birth_year,account_status,
  onboarding_completed,after_reminder_enabled,weekly_report_start_day,created_at,updated_at)
VALUES(94001,'migration@phase4.test','예선',1,'female',2000,'active',true,true,'mon',now(),now())
""");
        jdbc.update(
                "INSERT INTO"
                    + " before_logs(id,user_id,situation_type_id,scheduled_at,expected_score,worst_scenario,created_at,updated_at)"
                    + " VALUES(94001,94001,1,'2026-11-25',80,'걱정',now(),now())");
        var checksums =
                jdbc.queryForList(
                        "SELECT version,checksum FROM flyway_schema_history ORDER BY"
                            + " installed_rank");
        var current = Flyway.configure().dataSource(ds).load();
        assertThat(current.migrate().migrationsExecuted).isEqualTo(5);
        current.validate();
        assertThat(current.migrate().migrationsExecuted).isZero();
        assertThat(
                        jdbc.queryForList(
                                "SELECT version,checksum FROM flyway_schema_history WHERE"
                                    + " version::int<=10 ORDER BY installed_rank"))
                .isEqualTo(checksums);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT expected_score FROM before_logs WHERE id=94001",
                                Integer.class))
                .isEqualTo(80);
        assertThat(
                        jdbc.queryForList(
                                "SELECT version FROM flyway_schema_history WHERE version::int>=11"
                                    + " ORDER BY installed_rank",
                                String.class))
                .containsExactly("11", "12", "13", "14", "15");
    }
}
