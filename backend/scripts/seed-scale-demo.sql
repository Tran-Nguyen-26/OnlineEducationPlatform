-- Idempotent scale dataset for OEP demo & AWS $37 deployment:
--   * 10 additional instructors (gv.scale01..10@oep.demo)
--   * 1,000 students (sv.scale0001..1000@oep.demo) sharing existing demo password hash (ZERO BCrypt CPU spike)
--   * 6 subjects, 30 published courses (FREE_NAVIGATION & SEQUENTIAL, free & paid, 2 instructors each)
--   * 60 modules, 120 required lessons, 240 TEXT/LINK lesson contents (no heavy MP4 transcode cost)
--   * 30 question banks, 120 questions, 480 options, 60 quizzes (MINI_QUIZ + POST_TEST), 30 assignments
--   * 3,000 enrollments across ACTIVE / COMPLETED / ARCHIVED_STATIC + announcements & invite codes
--
-- Usage:
--   docker exec -i oep-prod-postgres-1 psql -U oep -d oep < backend/scripts/seed-scale-demo.sql

\set ON_ERROR_STOP on

WITH admin_actor AS (
    SELECT id FROM users WHERE role = 'ADMIN' ORDER BY is_root_admin DESC, created_at ASC LIMIT 1
),
pw_tmpl AS (
    SELECT ai.password_hash
    FROM auth_identities ai
    JOIN users u ON u.id = ai.user_id
    WHERE ai.provider = 'LOCAL'
    ORDER BY (u.email = 'hs01@oep.demo') DESC, u.created_at ASC
    LIMIT 1
),
-- 1. Seed 10 Instructors
ins_seed AS (
    SELECT
        g,
        md5('oep-scale-instructor-' || g)::uuid AS id,
        'gv.scale' || lpad(g::text, 2, '0') || '@oep.demo' AS email,
        (ARRAY['Nguyễn','Trần','Lê','Phạm','Hoàng','Huỳnh','Phan','Vũ','Đặng','Bùi'])[1 + ((g - 1) % 10)] || ' ' ||
        (ARRAY['Minh','Thu','Quang','Ngọc','Hải','Phương','Tuấn','Lan','Đức','Thảo'])[1 + ((g + 2) % 10)] || ' ' ||
        'GV' || lpad(g::text, 2, '0') AS full_name
    FROM generate_series(1, 10) g
),
ins_users AS (
    INSERT INTO users (id, account_status, created_at, email, role, updated_at, email_verified_at, is_root_admin)
    SELECT id, 'ACTIVE', now(), email, 'INSTRUCTOR', now(), now(), false FROM ins_seed
    ON CONFLICT (email) DO NOTHING
    RETURNING id
),
ins_auth AS (
    INSERT INTO auth_identities (id, created_at, must_change_password, password_hash, provider, user_id)
    SELECT md5('oep-scale-auth-i-' || s.g)::uuid, now(), false, (SELECT password_hash FROM pw_tmpl), 'LOCAL', s.id
    FROM ins_seed s
    JOIN ins_users iu ON iu.id = s.id
    ON CONFLICT DO NOTHING
),
ins_prof AS (
    INSERT INTO user_profiles (user_id, full_name, bio, updated_at)
    SELECT s.id, s.full_name, 'Giảng viên phụ trách giáo trình chuẩn hóa OEP Scale #' || s.g, now()
    FROM ins_seed s
    JOIN ins_users iu ON iu.id = s.id
    ON CONFLICT (user_id) DO NOTHING
),
-- 2. Seed 1,000 Students
stu_seed AS (
    SELECT
        g,
        md5('oep-scale-student-' || g)::uuid AS id,
        'sv.scale' || lpad(g::text, 4, '0') || '@oep.demo' AS email,
        (ARRAY['Nguyễn','Trần','Lê','Phạm','Hoàng','Võ','Đặng','Bùi','Đỗ','Ngô'])[1 + ((g - 1) % 10)] || ' ' ||
        (ARRAY['Văn','Thị','Minh','Gia','Hoàng','Ngọc','Đức','Thu','Anh','Bảo'])[1 + ((g / 10) % 10)] || ' ' ||
        'Học viên ' || lpad(g::text, 4, '0') AS full_name
    FROM generate_series(1, 1000) g
),
stu_users AS (
    INSERT INTO users (id, account_status, created_at, email, role, updated_at, email_verified_at, is_root_admin)
    SELECT id, 'ACTIVE', now(), email, 'STUDENT', now(), now(), false FROM stu_seed
    ON CONFLICT (email) DO NOTHING
    RETURNING id
),
stu_auth AS (
    INSERT INTO auth_identities (id, created_at, must_change_password, password_hash, provider, user_id)
    SELECT md5('oep-scale-auth-s-' || s.g)::uuid, now(), false, (SELECT password_hash FROM pw_tmpl), 'LOCAL', s.id
    FROM stu_seed s
    JOIN stu_users su ON su.id = s.id
    ON CONFLICT DO NOTHING
),
stu_prof AS (
    INSERT INTO user_profiles (user_id, full_name, updated_at)
    SELECT s.id, s.full_name, now()
    FROM stu_seed s
    JOIN stu_users su ON su.id = s.id
    ON CONFLICT (user_id) DO NOTHING
),
-- 3. Seed 6 Subjects (avoid duplicate name conflicts if some exist)
sub_seed AS (
    SELECT * FROM (VALUES
        (1, 'Công nghệ phần mềm', 'Kiến trúc hệ thống, kiểm thử và DevOps hiện đại'),
        (2, 'Khoa học dữ liệu & AI', 'Machine Learning, RAG, cơ sở dữ liệu vector và phân tích dữ liệu'),
        (3, 'Ngoại ngữ chuyên ngành', 'Tiếng Anh học thuật và giao tiếp công sở'),
        (4, 'Kỹ năng nghề nghiệp', 'Thuyết trình, làm việc nhóm và tư duy phản biện'),
        (5, 'Toán ứng dụng', 'Xác suất thống kê, tối ưu hóa và đại số tuyến tính'),
        (6, 'Quản trị dự án', 'Agile/Scrum, quản trị rủi ro và vận hành hệ thống')
    ) AS t(idx, name, description)
),
ins_subjects AS (
    INSERT INTO subjects (id, is_active, created_at, description, name, updated_at)
    SELECT md5('oep-scale-subject-' || idx)::uuid, true, now(), description, name, now()
    FROM sub_seed s
    WHERE NOT EXISTS (SELECT 1 FROM subjects ex WHERE lower(trim(ex.name)) = lower(trim(s.name)))
    ON CONFLICT DO NOTHING
),
resolved_subjects AS (
    SELECT ss.idx, COALESCE(ex.id, md5('oep-scale-subject-' || ss.idx)::uuid) AS subject_id, ss.name AS subject_name
    FROM sub_seed ss
    LEFT JOIN subjects ex ON lower(trim(ex.name)) = lower(trim(ss.name))
),
-- 4. Seed 30 Courses
course_seed AS (
    SELECT
        c AS idx,
        md5('oep-scale-course-' || c)::uuid AS course_id,
        rs.subject_id,
        rs.subject_name,
        format('Giáo trình %s — Học phần %s', lpad(c::text, 2, '0'), rs.subject_name) AS title,
        format('Giáo trình chuẩn hóa #%s thuộc chuyên ngành %s: lý thuyết cô đọng, bài tập thực hành và đánh giá năng lực.', c, rs.subject_name) AS description,
        CASE WHEN c % 2 = 0 THEN 'SEQUENTIAL' ELSE 'FREE_NAVIGATION' END AS learning_mode,
        CASE WHEN c % 3 = 0 THEN (300000 + (c % 5) * 150000)::numeric(12,2) ELSE NULL END AS fee_amount,
        md5('oep-scale-instructor-' || (1 + ((c - 1) % 10)))::uuid AS primary_instructor_id,
        md5('oep-scale-instructor-' || (1 + (c % 10)))::uuid AS secondary_instructor_id
    FROM generate_series(1, 30) c
    JOIN resolved_subjects rs ON rs.idx = 1 + ((c - 1) % 6)
),
ins_courses AS (
    INSERT INTO courses (
        id, capacity, created_at, description, start_at, end_at,
        learning_mode, lifecycle_status, title, updated_at,
        created_by, subject_id, fee_amount, passing_percent, quiz_weight_percent, version, access_period_days
    )
    SELECT
        cs.course_id, 200, now(), cs.description,
        now() - interval '15 days', now() + interval '90 days',
        cs.learning_mode, 'PUBLISHED', cs.title, now(),
        (SELECT id FROM admin_actor), cs.subject_id, cs.fee_amount, 70, 50, 1, 180
    FROM course_seed cs
    ON CONFLICT DO NOTHING
    RETURNING id
),
-- 2 instructors per course (satisfies essay course publish validation >= 2 instructors)
ins_ci AS (
    INSERT INTO course_instructors (added_at, added_by, course_id, instructor_id)
    SELECT now(), (SELECT id FROM admin_actor), cs.course_id, instr_id
    FROM course_seed cs
    CROSS JOIN LATERAL (VALUES (cs.primary_instructor_id), (cs.secondary_instructor_id)) v(instr_id)
    ON CONFLICT DO NOTHING
),
ins_codes AS (
    INSERT INTO course_invite_codes (id, is_active, code, created_at, course_id, created_by, max_uses, used_count, code_type)
    SELECT md5('oep-scale-code-' || cs.idx)::uuid, true, 'SCALE-C' || lpad(cs.idx::text, 2, '0'),
           now(), cs.course_id, (SELECT id FROM admin_actor), 500, 0, 'ENROLLMENT'
    FROM course_seed cs
    ON CONFLICT (code) DO NOTHING
),
-- 5. Seed 60 Modules + 120 Lessons + 240 Lesson Contents (TEXT + LINK)
mod_seed AS (
    SELECT
        cs.idx AS c_idx,
        cs.course_id,
        cs.primary_instructor_id,
        m AS m_pos,
        md5('oep-scale-mod-' || cs.idx || '-' || m)::uuid AS module_id,
        format('Chương %s: %s', m + 1, CASE WHEN m = 0 THEN 'Nền tảng & Khái niệm' ELSE 'Thực hành & Vận dụng' END) AS title
    FROM course_seed cs
    CROSS JOIN generate_series(0, 1) m
),
ins_mods AS (
    INSERT INTO course_modules (id, created_at, is_default, description, position, title, updated_at, course_id)
    SELECT module_id, now(), false, 'Nội dung chuẩn theo chương trình OEP', m_pos, title, now(), course_id
    FROM mod_seed
    ON CONFLICT DO NOTHING
),
lesson_seed AS (
    SELECT
        ms.c_idx,
        ms.course_id,
        ms.module_id,
        ms.primary_instructor_id,
        ms.m_pos,
        l AS l_pos,
        md5('oep-scale-lesson-' || ms.c_idx || '-' || ms.m_pos || '-' || l)::uuid AS lesson_id,
        format('Bài %s.%s: Chuyên đề %s', ms.m_pos + 1, l + 1, ms.c_idx) AS title
    FROM mod_seed ms
    CROSS JOIN generate_series(0, 1) l
),
ins_lessons AS (
    INSERT INTO lessons (id, created_at, description, position, is_required, title, updated_at, module_id)
    SELECT lesson_id, now(), 'Bài học bắt buộc trong lộ trình khóa học', l_pos, true, title, now(), module_id
    FROM lesson_seed
    ON CONFLICT DO NOTHING
),
ins_text_contents AS (
    INSERT INTO lesson_contents (
        id, content_type, created_at, position, text_content, title, updated_at,
        upload_status, version_number, created_by, lesson_id
    )
    SELECT
        md5('oep-scale-lc-text-' || ls.c_idx || '-' || ls.m_pos || '-' || ls.l_pos)::uuid,
        'TEXT', now(), 0,
        format('# %s' || E'\n\n' || 'Tài liệu học tập cho Giáo trình %s. Sinh viên cần nắm vững mục tiêu bài học, ví dụ minh họa và hoàn thành bài kiểm tra trắc nghiệm cuối chương.', ls.title, lpad(ls.c_idx::text, 2, '0')),
        'Tài liệu đọc chính', now(), 'AVAILABLE', 1, ls.primary_instructor_id, ls.lesson_id
    FROM lesson_seed ls
    ON CONFLICT DO NOTHING
),
ins_link_contents AS (
    INSERT INTO lesson_contents (
        id, content_type, created_at, external_url, position, title, updated_at,
        upload_status, version_number, created_by, lesson_id
    )
    SELECT
        md5('oep-scale-lc-link-' || ls.c_idx || '-' || ls.m_pos || '-' || ls.l_pos)::uuid,
        'LINK', now(), 'https://www.youtube.com/watch?v=dQw4w9WgXcQ', 1,
        'Video tham khảo bài giảng', now(), 'AVAILABLE', 1, ls.primary_instructor_id, ls.lesson_id
    FROM lesson_seed ls
    ON CONFLICT DO NOTHING
),
-- 6. Seed 30 Question Banks, 120 Questions, 480 Options, 60 Quizzes (MINI_QUIZ + POST_TEST), 30 Assignments
bank_seed AS (
    SELECT cs.idx, cs.course_id, cs.primary_instructor_id, md5('oep-scale-bank-' || cs.idx)::uuid AS bank_id
    FROM course_seed cs
),
ins_banks AS (
    INSERT INTO question_banks (id, created_at, name, course_id, created_by)
    SELECT bank_id, now(), 'Ngân hàng câu hỏi Giáo trình ' || lpad(idx::text, 2, '0'), course_id, primary_instructor_id
    FROM bank_seed
    ON CONFLICT DO NOTHING
),
q_seed AS (
    SELECT
        bs.idx AS c_idx,
        bs.course_id,
        bs.bank_id,
        bs.primary_instructor_id,
        qi,
        md5('oep-scale-q-' || bs.idx || '-' || qi)::uuid AS question_id,
        format('Câu hỏi %s (Giáo trình %s): Nguyên tắc cốt lõi cần áp dụng là gì?', qi, lpad(bs.idx::text, 2, '0')) AS question_text
    FROM bank_seed bs
    CROSS JOIN generate_series(1, 4) qi
),
ins_questions AS (
    INSERT INTO questions (id, created_at, question_text, question_type, updated_at, created_by, question_bank_id)
    SELECT question_id, now(), question_text, 'SINGLE_CHOICE', now(), primary_instructor_id, bank_id
    FROM q_seed
    ON CONFLICT DO NOTHING
),
ins_options AS (
    INSERT INTO question_options (id, is_correct, option_text, position, question_id)
    SELECT
        md5('oep-scale-opt-' || qs.c_idx || '-' || qs.qi || '-' || oi)::uuid,
        (oi = 0),
        CASE oi
            WHEN 0 THEN 'Đáp án chuẩn xác theo tài liệu giáo trình'
            WHEN 1 THEN 'Phương án gây nhiễu A'
            WHEN 2 THEN 'Phương án gây nhiễu B'
            ELSE 'Phương án gây nhiễu C'
        END,
        oi,
        qs.question_id
    FROM q_seed qs
    CROSS JOIN generate_series(0, 3) oi
    ON CONFLICT DO NOTHING
),
quiz_seed AS (
    SELECT
        cs.idx AS c_idx,
        cs.course_id,
        cs.primary_instructor_id,
        qt.quiz_type,
        qt.weight_percent,
        qt.max_attempts,
        qt.offset_q,
        md5('oep-scale-quiz-' || cs.idx || '-' || qt.quiz_type)::uuid AS quiz_id,
        CASE qt.quiz_type
            WHEN 'MINI_QUIZ' THEN 'Mini Quiz ôn tập Chương 1'
            ELSE 'Bài kiểm tra tổng hợp (Post-test)'
        END AS title,
        md5('oep-scale-lesson-' || cs.idx || '-' || CASE WHEN qt.quiz_type = 'MINI_QUIZ' THEN '0-1' ELSE '1-1' END)::uuid AS lesson_id
    FROM course_seed cs
    CROSS JOIN (VALUES
        ('MINI_QUIZ', 0, 10, 0),
        ('POST_TEST', 50, 3, 2)
    ) AS qt(quiz_type, weight_percent, max_attempts, offset_q)
),
ins_quizzes AS (
    INSERT INTO quizzes (
        id, created_at, deadline, description, grading_policy, is_locked, max_attempts,
        question_source, randomize_answers, randomize_questions, show_correct_answers, show_score,
        time_limit_seconds, title, updated_at, course_id, created_by, lesson_id, version, quiz_type, weight_percent
    )
    SELECT
        quiz_id, now(), now() + interval '45 days', 'Bài đánh giá chuẩn của giáo trình',
        'HIGHEST', false, max_attempts, 'MANUAL', true, false, true, true,
        900, title, now(), course_id, primary_instructor_id, lesson_id, 1, quiz_type, weight_percent
    FROM quiz_seed
    ON CONFLICT DO NOTHING
),
ins_quiz_q AS (
    INSERT INTO quiz_questions (points, position, question_id, quiz_id)
    SELECT
        50.00,
        q_pos,
        md5('oep-scale-q-' || qz.c_idx || '-' || (qz.offset_q + q_pos + 1))::uuid,
        qz.quiz_id
    FROM quiz_seed qz
    CROSS JOIN generate_series(0, 1) q_pos
    ON CONFLICT DO NOTHING
),
ins_assignments AS (
    INSERT INTO assignments (
        id, allow_files, allow_late_submission, allow_text, created_at, deadline, instructions,
        max_score, max_submissions, title, updated_at, course_id, created_by, lesson_id, blind_grading, weight_percent
    )
    SELECT
        md5('oep-scale-assign-' || cs.idx)::uuid,
        true, false, true, now(), now() + interval '30 days',
        'Trình bày tóm tắt kiến thức trọng tâm và bài tập thực hành (>= 50 từ / 300 ký tự).',
        100.00, 3, 'Bài tập thực hành Giáo trình ' || lpad(cs.idx::text, 2, '0'),
        now(), cs.course_id, cs.primary_instructor_id,
        md5('oep-scale-lesson-' || cs.idx || '-1-0')::uuid, true, 50
    FROM course_seed cs
    ON CONFLICT DO NOTHING
),
ins_announcements AS (
    INSERT INTO course_announcements (id, content, created_at, title, author_id, course_id)
    SELECT
        md5('oep-scale-ann-' || cs.idx)::uuid,
        'Chào mừng bạn tham gia giáo trình chuẩn hóa. Vui lòng hoàn thành bài học theo thứ tự và làm đủ quiz/bài tập.',
        now(), 'Thông báo khai giảng Giáo trình ' || lpad(cs.idx::text, 2, '0'),
        cs.primary_instructor_id, cs.course_id
    FROM course_seed cs
    ON CONFLICT DO NOTHING
),
-- 7. Seed ~3,000 Enrollments (each of the 1,000 students in 3 courses modulo 30)
enroll_seed AS (
    SELECT
        ss.g AS s_idx,
        ss.id AS student_id,
        1 + ((ss.g + slot - 1) % 30) AS c_idx,
        CASE
            WHEN (ss.g + slot) % 20 = 0 THEN 'ARCHIVED_STATIC'
            WHEN (ss.g + slot) % 10 = 0 THEN 'COMPLETED'
            ELSE 'ACTIVE'
        END AS status
    FROM stu_seed ss
    CROSS JOIN generate_series(0, 2) slot
)
INSERT INTO enrollments (id, enrolled_at, completed_at, archived_at, access_expires_at, status, course_id, invite_code_id, student_id)
SELECT
    md5('oep-scale-enroll-' || es.s_idx || '-' || es.c_idx)::uuid,
    now() - interval '10 days',
    CASE WHEN es.status = 'COMPLETED' THEN now() - interval '1 day' ELSE NULL END,
    CASE WHEN es.status = 'ARCHIVED_STATIC' THEN now() - interval '1 day' ELSE NULL END,
    CASE WHEN es.status = 'ARCHIVED_STATIC' THEN now() - interval '1 day' ELSE now() + interval '170 days' END,
    es.status,
    md5('oep-scale-course-' || es.c_idx)::uuid,
    md5('oep-scale-code-' || es.c_idx)::uuid,
    es.student_id
FROM enroll_seed es
ON CONFLICT DO NOTHING;

SELECT
    (SELECT count(*) FROM users) AS total_users,
    (SELECT count(*) FROM users WHERE email LIKE 'sv.scale%@oep.demo') AS scale_students,
    (SELECT count(*) FROM courses) AS total_courses,
    (SELECT count(*) FROM lessons) AS total_lessons,
    (SELECT count(*) FROM enrollments) AS total_enrollments;
