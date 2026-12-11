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
        assertEquals("13", flyway.info().current().getVersion().getVersion(), "latest migration is V13");


        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement s = c.createStatement()) {
            assertEquals(1, scalar(s, "select count(*) from information_schema.tables where table_name = 'shedlock'"));
            assertEquals(5, scalar(s, "select count(*) from information_schema.columns where table_name = 'lesson_contents' and column_name in ('transcode_status','hls_prefix','vtt_storage_key','vtt_file_name','learning_outcome_id')"));
            assertEquals(2, scalar(s, "select count(*) from information_schema.columns where table_name = 'outbox_events' and column_name in ('next_attempt_at','last_error')"));
            assertEquals(2, scalar(s, "select count(*) from information_schema.columns where table_name = 'assignments' and column_name in ('blind_grading','weight_percent')"));
            assertEquals(1, scalar(s, "select count(*) from information_schema.columns where table_name = 'assignment_submissions' and column_name = 'version'"));
            assertEquals(1, scalar(s, "select count(*) from information_schema.columns where table_name = 'assignment_grades' and column_name = 'version'"));
            assertEquals(1, scalar(s, "select count(*) from information_schema.columns where table_name = 'grade_appeals' and column_name = 'version'"));
            assertEquals(1, scalar(s, "select count(*) from information_schema.columns where table_name = 'quiz_answers' and column_name = 'graded_by'"));
            assertEquals(5, scalar(s, "select count(*) from information_schema.columns where table_name = 'users' and column_name in ('consent_at','is_root_admin','email_verified_at','last_login_at','dormant_at')"));
            assertEquals(4, scalar(s, "select count(*) from information_schema.columns where table_name = 'refresh_tokens' and column_name in ('device_id','last_used_at','ip_address','access_jti')"));
            assertEquals(3, scalar(s, "select count(*) from information_schema.tables where table_name in ('email_verification_tokens','account_privacy_requests','video_heartbeat_logs')"));
            assertEquals(8, scalar(s, "select count(*) from information_schema.columns where table_name = 'course_invite_codes' and column_name in ('max_uses','used_count','code_type','extension_days','batch_id','revoked_at','revoked_reason','reissued_from_id')"));
            // V10 (Wave 2) assertions
            assertEquals(3, scalar(s, "select count(*) from information_schema.tables where table_name in ('learning_outcomes','assignment_rubric_criteria','content_issue_flags')"));
            assertEquals(1, scalar(s, "select count(*) from information_schema.columns where table_name = 'courses' and column_name = 'access_period_days'"));
            assertEquals(1, scalar(s, "select count(*) from information_schema.columns where table_name = 'courses' and column_name = 'learning_mode' and column_default like '%SEQUENTIAL%'"));
            assertEquals(1, scalar(s, "select count(*) from information_schema.columns where table_name = 'lessons' and column_name = 'learning_outcome_id'"));
            assertEquals(2, scalar(s, "select count(*) from information_schema.columns where table_name = 'questions' and column_name in ('learning_outcome_id','bloom_level')"));
            assertEquals(2, scalar(s, "select count(*) from information_schema.columns where table_name = 'quizzes' and column_name in ('quiz_type','weight_percent')"));
            assertEquals(1, scalar(s, "select count(*) from information_schema.columns where table_name = 'quizzes' and column_name = 'quiz_type' and column_default like '%POST_TEST%'"));
            assertEquals(2, scalar(s, "select count(*) from information_schema.columns where table_name = 'enrollments' and column_name in ('access_expires_at','archived_at')"));
            assertEquals(1, scalar(s, "select count(*) from information_schema.columns where table_name = 'lesson_completion_rules' and column_name = 'require_doc_read'"));
            assertEquals(5, scalar(s, "select count(*) from information_schema.columns where table_name = 'lesson_progress' and column_name in ('watched_seconds','watched_buckets','doc_read_at','fast_tracked','fast_track_source_quiz_id')"));
            assertEquals(1, scalar(s, "select count(*) from information_schema.columns where table_name = 'messages' and column_name = 'video_timestamp_seconds'"));
            // V11 (Wave 3) assertions
            assertEquals(1, scalar(s, "select count(*) from information_schema.tables where table_name = 'assignment_grade_rubric_scores'"));
            assertEquals(8, scalar(s, "select count(*) from information_schema.columns where table_name = 'assignment_grade_rubric_scores' and column_name in ('id','grade_id','criterion_id','criterion_title','max_points','awarded_points','comment','position')"));
            assertEquals(3, scalar(s, "select count(*) from information_schema.columns where table_name = 'quizzes' and column_name in ('start_time','end_time','module_id')"));
            assertEquals(2, scalar(s, "select count(*) from information_schema.columns where table_name = 'quiz_attempts' and column_name in ('interaction_timestamp','queued_at')"));
            assertEquals(1, scalar(s, "select count(*) from information_schema.columns where table_name = 'quiz_answers' and column_name = 'interaction_timestamp'"));
            assertEquals(4, scalar(s, "select count(*) from information_schema.columns where table_name = 'assignment_submissions' and column_name in ('claimed_by','claimed_at','claim_expires_at','lock_token')"));
            assertEquals(2, scalar(s, "select count(*) from information_schema.columns where table_name = 'submission_files' and column_name in ('extracted_word_count','extracted_char_count')"));
            // V13 AI Tutor mistake-review snapshot
            assertEquals(1, scalar(s, "select count(*) from information_schema.columns where table_name = 'quiz_answers' and column_name = 'review_snapshot_hash'"));
            // V12 (Wave 4) assertions
            assertEquals(2, scalar(s, "select count(*) from information_schema.tables where table_name in ('course_surveys','ai_mistake_explanations')"));
            assertEquals(6, scalar(s, "select count(*) from information_schema.columns where table_name = 'certificates' and column_name in ('final_percent','open_badge_json','open_badge_jwt','badge_kid','revoked_at','revocation_reason')"));
            assertTrue(scalar(s, "select count(*) from information_schema.tables where table_schema = 'public'") >= 55);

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
