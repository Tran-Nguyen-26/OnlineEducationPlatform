package com.oep.corelms.db;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A brand-new Postgres must come up through the Flyway migrations alone (what every fresh environment does). */
@Testcontainers(disabledWithoutDocker = true)
class MigrationsTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.14");

    @Test
    void freshDatabaseMigratesToLatestAndHasExpectedSchema() throws Exception {
        Flyway flyway = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load();
        var result = flyway.migrate();
        assertTrue(result.success);
        assertEquals("8", flyway.info().current().getVersion().getVersion(), "latest migration is V8");

        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement s = c.createStatement()) {
            assertEquals(1, scalar(s, "select count(*) from information_schema.tables where table_name = 'shedlock'"));
            assertEquals(4, scalar(s, "select count(*) from information_schema.columns where table_name = 'lesson_contents' and column_name in ('transcode_status','hls_prefix','vtt_storage_key','vtt_file_name')"));
            assertEquals(2, scalar(s, "select count(*) from information_schema.columns where table_name = 'outbox_events' and column_name in ('next_attempt_at','last_error')"));
            assertEquals(1, scalar(s, "select count(*) from information_schema.columns where table_name = 'assignments' and column_name = 'blind_grading'"));
            assertEquals(1, scalar(s, "select count(*) from information_schema.columns where table_name = 'assignment_submissions' and column_name = 'version'"));
            assertEquals(1, scalar(s, "select count(*) from information_schema.columns where table_name = 'assignment_grades' and column_name = 'version'"));
            assertEquals(1, scalar(s, "select count(*) from information_schema.columns where table_name = 'grade_appeals' and column_name = 'version'"));
            assertEquals(1, scalar(s, "select count(*) from information_schema.columns where table_name = 'quiz_answers' and column_name = 'graded_by'"));
            assertEquals(5, scalar(s, "select count(*) from information_schema.columns where table_name = 'users' and column_name in ('consent_at','is_root_admin','email_verified_at','last_login_at','dormant_at')"));
            assertEquals(4, scalar(s, "select count(*) from information_schema.columns where table_name = 'refresh_tokens' and column_name in ('device_id','last_used_at','ip_address','access_jti')"));
            assertEquals(3, scalar(s, "select count(*) from information_schema.tables where table_name in ('email_verification_tokens','account_privacy_requests','video_heartbeat_logs')"));
            assertEquals(2, scalar(s, "select count(*) from information_schema.columns where table_name = 'course_invite_codes' and column_name in ('max_uses','used_count')"));
            assertTrue(scalar(s, "select count(*) from information_schema.tables where table_schema = 'public'") >= 51);

            // Verify partial unique index rejects creating a second root admin
            s.executeUpdate("INSERT INTO users (id, email, role, account_status, is_root_admin, created_at, updated_at) " +
                    "VALUES (gen_random_uuid(), 'root1@oep.local', 'ADMIN', 'ACTIVE', true, now(), now())");
            boolean secondRootRejected = false;
            try {
                s.executeUpdate("INSERT INTO users (id, email, role, account_status, is_root_admin, created_at, updated_at) " +
                        "VALUES (gen_random_uuid(), 'root2@oep.local', 'ADMIN', 'ACTIVE', true, now(), now())");
            } catch (Exception ex) {
                secondRootRejected = true;
            }
            assertTrue(secondRootRejected, "uq_users_single_root_admin must reject a second is_root_admin=true row");
        }
    }

    private static long scalar(Statement s, String sql) throws Exception {
        try (ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }
}
