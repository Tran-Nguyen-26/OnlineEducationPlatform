package com.oep.assessment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.oep.assessment.dto.DraftAnswerPayload;
import com.oep.assessment.dto.SubmitAttemptRequest;
import com.oep.assessment.dto.SubmitAttemptRequest.AnswerInput;
import com.oep.assessment.dto.SyncDraftRequest;
import com.oep.assessment.repository.CourseRepository;
import com.oep.assessment.repository.EnrollmentRepository;
import com.oep.assessment.repository.LessonContentRepository;
import com.oep.assessment.repository.LessonRepository;
import com.oep.assessment.repository.QuestionOptionRepository;
import com.oep.assessment.repository.QuizAnswerRepository;
import com.oep.assessment.repository.QuizAttemptRepository;
import com.oep.assessment.repository.QuizQuestionRepository;
import com.oep.assessment.repository.QuizRepository;
import com.oep.assessment.repository.QuizResultRepository;
import com.oep.assessment.repository.UserProfileRepository;
import com.oep.assessment.repository.UserRepository;
import com.oep.assessment.repository.VideoHeartbeatLogRepository;
import com.oep.assessment.service.ActiveExamLockService;
import com.oep.assessment.service.NotificationPublisher;
import com.oep.assessment.service.QuizAttemptService;
import com.oep.assessment.service.QuizAttemptService.PrewarmPublicPayload;
import com.oep.coremodel.constant.MessagingConstants;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.course.CourseModule;
import com.oep.coremodel.entity.course.LearningOutcome;
import com.oep.coremodel.entity.course.Lesson;
import com.oep.coremodel.entity.course.LessonContent;
import com.oep.coremodel.entity.course.Subject;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.enrollment.VideoHeartbeatLog;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.identity.UserProfile;
import com.oep.coremodel.entity.quiz.Question;
import com.oep.coremodel.entity.quiz.QuestionOption;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.entity.quiz.QuizQuestion;
import com.oep.coremodel.entity.quiz.QuizQuestionId;
import com.oep.coremodel.entity.quiz.QuizResult;
import com.oep.coremodel.entity.registration.CourseInviteCode;
import com.oep.coremodel.enums.AccountStatus;
import com.oep.coremodel.enums.BloomLevel;
import com.oep.coremodel.enums.ContentType;
import com.oep.coremodel.enums.CourseLifecycleStatus;
import com.oep.coremodel.enums.EnrollmentStatus;
import com.oep.coremodel.enums.QuestionType;
import com.oep.coremodel.enums.QuizAttemptStatus;
import com.oep.coremodel.enums.QuizType;
import com.oep.coremodel.enums.UploadStatus;
import com.oep.coremodel.enums.UserRole;
import com.oep.coremodel.event.ExamSubmissionQueuedEvent;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import software.amazon.awssdk.services.s3.S3Client;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "oep.storage.endpoint=http://localhost:9000",
        "oep.storage.access-key=oep",
        "oep.storage.secret-key=oep_secret",
        "oep.storage.bucket=oep-content",
        "spring.rabbitmq.listener.simple.auto-startup=false"
})
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
class Wave3ExamEngineTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.14");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @MockBean private JwtDecoder jwtDecoder;
    @MockBean private S3Client s3Client;
    @MockBean private NotificationPublisher notificationPublisher;
    @MockBean private RabbitTemplate rabbitTemplate;

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        String migrationDir = Files.isDirectory(Path.of("../core-lms-service/src/main/resources/db/migration"))
                ? "filesystem:../core-lms-service/src/main/resources/db/migration"
                : "filesystem:core-lms-service/src/main/resources/db/migration";
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations(migrationDir)
                .load()
                .migrate();
        registry.add("oep.datasource.primary.jdbc-url", POSTGRES::getJdbcUrl);
        registry.add("oep.datasource.primary.username", POSTGRES::getUsername);
        registry.add("oep.datasource.primary.password", POSTGRES::getPassword);
        registry.add("oep.datasource.replica.jdbc-url", POSTGRES::getJdbcUrl);
        registry.add("oep.datasource.replica.username", POSTGRES::getUsername);
        registry.add("oep.datasource.replica.password", POSTGRES::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired UserProfileRepository profiles;
    @Autowired CourseRepository courses;
    @Autowired EnrollmentRepository enrollments;
    @Autowired LessonRepository lessons;
    @Autowired LessonContentRepository lessonContents;
    @Autowired VideoHeartbeatLogRepository heartbeatLogs;
    @Autowired QuizRepository quizzes;
    @Autowired QuizAttemptRepository quizAttempts;
    @Autowired QuizAnswerRepository quizAnswers;
    @Autowired QuizResultRepository quizResults;
    @Autowired QuestionOptionRepository options;
    @Autowired QuizQuestionRepository quizQuestions;
    @Autowired QuizAttemptService quizAttemptService;
    @Autowired StringRedisTemplate redis;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired jakarta.persistence.EntityManager em;
    @Autowired PlatformTransactionManager txManager;

    private record Fixture(
            User admin,
            User student,
            Course course,
            CourseModule module,
            Lesson lesson,
            LessonContent video,
            Enrollment enrollment,
            LearningOutcome lo) {}

    private Fixture createBaseFixture() {
        return new TransactionTemplate(txManager).execute(s -> {
            User admin = mkUser("adm-" + UUID.randomUUID().toString().substring(0, 6) + "@w3.local", UserRole.ADMIN);
            User student = mkUser("stu-" + UUID.randomUUID().toString().substring(0, 6) + "@w3.local", UserRole.STUDENT);

            Subject sub = new Subject();
            sub.setName("W3-" + UUID.randomUUID().toString().substring(0, 6));
            em.persist(sub);

            Course c = new Course();
            c.setTitle("Wave 3 Course");
            c.setSubject(sub);
            c.setCreatedBy(admin);
            c.setLifecycleStatus(CourseLifecycleStatus.PUBLISHED);
            c = courses.save(c);

            CourseModule m = new CourseModule();
            m.setCourse(c);
            m.setTitle("Module 1");
            m.setPosition(0);
            em.persist(m);

            LearningOutcome lo = new LearningOutcome();
            lo.setCourse(c);
            lo.setCode("LO-01");
            lo.setTitle("Hiểu nguyên lý lập trình hướng đối tượng");
            lo.setBloomLevel(BloomLevel.UNDERSTAND);
            lo.setPosition(0);
            em.persist(lo);

            Lesson l = new Lesson();
            l.setModule(m);
            l.setTitle("Lesson 1");
            l.setPosition(0);
            l = lessons.save(l);

            LessonContent v = new LessonContent();
            v.setLesson(l);
            v.setContentType(ContentType.VIDEO);
            v.setTitle("Video 1");
            v.setDurationSeconds(100);
            v.setUploadStatus(UploadStatus.AVAILABLE);
            v = lessonContents.save(v);

            CourseInviteCode ic = new CourseInviteCode();
            ic.setCourse(c);
            ic.setCode("W3-" + UUID.randomUUID().toString().substring(0, 6));
            ic.setCreatedBy(admin);
            em.persist(ic);

            Enrollment e = new Enrollment();
            e.setCourse(c);
            e.setStudent(student);
            e.setInviteCode(ic);
            e.setStatus(EnrollmentStatus.ACTIVE);
            e = enrollments.save(e);

            return new Fixture(admin, student, c, m, l, v, e, lo);
        });
    }

    private record QuizWithQuestion(Quiz quiz, Question question, QuestionOption correct, QuestionOption wrong) {}

    private QuizWithQuestion createQuizWithSingleQuestion(Fixture f, QuizType type, int maxAttempts, boolean showCorrect,
                                                          Integer timeLimit, Instant start, Instant end) {
        return new TransactionTemplate(txManager).execute(s -> {
            Quiz q = new Quiz();
            q.setCourse(f.course());
            q.setModule(f.module());
            q.setLesson(f.lesson());
            q.setCreatedBy(f.admin());
            q.setTitle("Quiz " + type);
            q.setQuizType(type);
            q.setMaxAttempts(maxAttempts);
            q.setShowScore(true);
            q.setShowCorrectAnswers(showCorrect);
            q.setTimeLimitSeconds(timeLimit);
            q.setStartTime(start);
            q.setEndTime(end);
            q = quizzes.save(q);

            Question qu = new Question();
            qu.setQuestionType(QuestionType.SINGLE_CHOICE);
            qu.setQuestionText("OOP có mấy tính chất cơ bản?");
            qu.setLearningOutcome(f.lo());
            em.persist(qu);

            QuestionOption okOpt = new QuestionOption();
            okOpt.setQuestion(qu); okOpt.setOptionText("4"); okOpt.setCorrect(true); okOpt.setPosition(0);
            okOpt = options.save(okOpt);

            QuestionOption badOpt = new QuestionOption();
            badOpt.setQuestion(qu); badOpt.setOptionText("2"); badOpt.setCorrect(false); badOpt.setPosition(1);
            badOpt = options.save(badOpt);

            QuizQuestion qq = new QuizQuestion();
            qq.setId(new QuizQuestionId(q.getId(), qu.getId()));
            qq.setQuiz(q); qq.setQuestion(qu); qq.setPoints(BigDecimal.TEN);
            quizQuestions.save(qq);
            return new QuizWithQuestion(q, qu, okOpt, badOpt);
        });
    }

    @Test
    void miniQuizAllowsUnlimitedRetakesSkipsExamLockAndReturnsSocraticHintsBelow70() {
        Fixture f = createBaseFixture();
        QuizWithQuestion mq = createQuizWithSingleQuestion(f, QuizType.MINI_QUIZ, 1, true, 300, null, null);

        // Attempt 1 (fail 0/10) -> no active_exam lock acquired, Socratic hints populated, correct answers hidden
        var s1 = quizAttemptService.startAttempt(mq.quiz().getId(), f.student().getId(), "dev-1", false, "1.1.1.1", "UA");
        assertNull(redis.opsForValue().get(ActiveExamLockService.KEY_PREFIX + f.student().getId()));
        assertEquals(QuizType.MINI_QUIZ, s1.quizType());

        var r1 = quizAttemptService.submitAttempt(s1.attemptId(), f.student().getId(),
                new SubmitAttemptRequest(List.of(new AnswerInput(mq.question().getId(), List.of(mq.wrong().getId()), null))));
        assertEquals(0, BigDecimal.ZERO.compareTo(r1.score()));
        assertTrue(r1.questionResults().isEmpty(), "MINI_QUIZ < 70% must suppress showCorrectAnswers");
        assertNotNull(r1.socraticHints());
        assertFalse(r1.socraticHints().isEmpty());
        assertTrue(r1.socraticHints().stream().anyMatch(h -> h.contains("LO-01") || h.contains("Lesson 1")));

        // Attempt 2 & 3 allowed despite maxAttempts = 1; passing >= 70% reveals answers and clears hints
        var s2 = quizAttemptService.startAttempt(mq.quiz().getId(), f.student().getId());
        var r2 = quizAttemptService.submitAttempt(s2.attemptId(), f.student().getId(),
                new SubmitAttemptRequest(List.of(new AnswerInput(mq.question().getId(), List.of(mq.correct().getId()), null))));
        assertEquals(0, BigDecimal.TEN.compareTo(r2.score()));
        assertEquals(1, r2.questionResults().size());
        assertNull(r2.socraticHints());

        assertDoesNotThrow(() -> quizAttemptService.startAttempt(mq.quiz().getId(), f.student().getId()));
    }

    @Test
    void postTestSuppressesAnswersWhileWindowOpenAndEnforces24hCooldownPlus100PercentVideoRemediation() {
        Fixture f = createBaseFixture();
        Instant now = Instant.now();
        QuizWithQuestion pt = createQuizWithSingleQuestion(
                f, QuizType.POST_TEST, 3, true, 600, now.minus(1, ChronoUnit.HOURS), now.plus(2, ChronoUnit.HOURS));

        // Pre-failure video heartbeat does NOT satisfy post-failure remediation
        new TransactionTemplate(txManager).executeWithoutResult(s -> {
            VideoHeartbeatLog oldLog = new VideoHeartbeatLog();
            oldLog.setUser(f.student());
            oldLog.setEnrollment(f.enrollment());
            oldLog.setLesson(f.lesson());
            oldLog.setContent(f.video());
            oldLog.setDeviceId("d1");
            oldLog.setSessionId("s1");
            oldLog.setPositionSeconds(100);
            oldLog.setDeltaSeconds(100);
            heartbeatLogs.save(oldLog);
        });

        var s1 = quizAttemptService.startAttempt(pt.quiz().getId(), f.student().getId());
        var r1 = quizAttemptService.submitAttempt(s1.attemptId(), f.student().getId(),
                new SubmitAttemptRequest(List.of(new AnswerInput(pt.question().getId(), List.of(pt.wrong().getId()), null))));
        assertTrue(r1.questionResults().isEmpty(), "POST_TEST must hide correct answers while window is open");

        // StudentQuizResponse shows remediation + cooldown
        var list = quizAttemptService.listForCourse(f.course().getId(), f.student().getId());
        var dto1 = list.stream().filter(q -> q.id().equals(pt.quiz().getId())).findFirst().orElseThrow();
        assertFalse(dto1.canAttempt());
        assertTrue(dto1.remediationRequired());
        assertEquals(0, dto1.remediationVideoPercent());
        assertNotNull(dto1.cooldownUntil());

        // Immediate retake -> RETAKE_COOLDOWN_ACTIVE
        assertEquals(ErrorCode.RETAKE_COOLDOWN_ACTIVE, assertThrows(BusinessException.class, () ->
                quizAttemptService.startAttempt(pt.quiz().getId(), f.student().getId())).getCode());

        // Backdate attempt submittedAt by 25h -> cooldown over, still missing video remediation -> REMEDIATION_REQUIRED
        Instant past25h = Instant.now().minus(25, ChronoUnit.HOURS);
        jdbc.update("update quiz_attempts set submitted_at = ? where id = ?",
                java.sql.Timestamp.from(past25h), s1.attemptId());
        jdbc.update("update video_heartbeat_logs set created_at = ? where user_id = ?",
                java.sql.Timestamp.from(past25h.minus(1, ChronoUnit.HOURS)), f.student().getId());

        assertEquals(ErrorCode.REMEDIATION_REQUIRED, assertThrows(BusinessException.class, () ->
                quizAttemptService.startAttempt(pt.quiz().getId(), f.student().getId())).getCode());

        // Watch 50% after failure -> still REMEDIATION_REQUIRED (50%)
        new TransactionTemplate(txManager).executeWithoutResult(s -> {
            VideoHeartbeatLog h1 = new VideoHeartbeatLog();
            h1.setUser(f.student()); h1.setEnrollment(f.enrollment()); h1.setLesson(f.lesson()); h1.setContent(f.video());
            h1.setDeviceId("d1"); h1.setSessionId("s2"); h1.setPositionSeconds(50); h1.setDeltaSeconds(50);
            heartbeatLogs.save(h1);
        });
        assertEquals(ErrorCode.REMEDIATION_REQUIRED, assertThrows(BusinessException.class, () ->
                quizAttemptService.startAttempt(pt.quiz().getId(), f.student().getId())).getCode());

        // Watch remaining 50% -> 100% -> retake allowed!
        new TransactionTemplate(txManager).executeWithoutResult(s -> {
            VideoHeartbeatLog h2 = new VideoHeartbeatLog();
            h2.setUser(f.student()); h2.setEnrollment(f.enrollment()); h2.setLesson(f.lesson()); h2.setContent(f.video());
            h2.setDeviceId("d1"); h2.setSessionId("s2"); h2.setPositionSeconds(100); h2.setDeltaSeconds(50);
            heartbeatLogs.save(h2);
        });
        var dto2 = quizAttemptService.listForCourse(f.course().getId(), f.student().getId())
                .stream().filter(q -> q.id().equals(pt.quiz().getId())).findFirst().orElseThrow();
        assertFalse(dto2.remediationRequired());
        assertEquals(100, dto2.remediationVideoPercent());
        assertTrue(dto2.canAttempt());
        assertDoesNotThrow(() -> quizAttemptService.startAttempt(pt.quiz().getId(), f.student().getId()));
    }

    @Test
    void massExamPrewarmCacheHitLateEntryDraftSyncAndAsync202WithOutboxFallback() throws Exception {
        Fixture f = createBaseFixture();
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);

        // 1. Not started yet -> EXAM_NOT_STARTED
        QuizWithQuestion futureExam = createQuizWithSingleQuestion(
                f, QuizType.MASS_EXAM, 1, false, 1800, now.plus(10, ChronoUnit.MINUTES), now.plus(40, ChronoUnit.MINUTES));
        assertEquals(ErrorCode.EXAM_NOT_STARTED, assertThrows(BusinessException.class, () ->
                quizAttemptService.startAttempt(futureExam.quiz().getId(), f.student().getId())).getCode());

        // 2. Past 15m late entry window -> EXAM_LATE_ENTRY_CLOSED for new attempt
        QuizWithQuestion lateExam = createQuizWithSingleQuestion(
                f, QuizType.MASS_EXAM, 1, false, 3600, now.minus(20, ChronoUnit.MINUTES), now.plus(40, ChronoUnit.MINUTES));
        assertEquals(ErrorCode.EXAM_LATE_ENTRY_CLOSED, assertThrows(BusinessException.class, () ->
                quizAttemptService.startAttempt(lateExam.quiz().getId(), f.student().getId())).getCode());

        // 3. Open Mass Exam with Prewarm cache hit (distinct question text proves Redis prewarm was read instead of DB)
        Instant start = now.minus(2, ChronoUnit.MINUTES);
        Instant end = now.plus(10, ChronoUnit.MINUTES); // 10m left < 30m timeLimit -> remainingSeconds capped to <= 600
        QuizWithQuestion openExam = createQuizWithSingleQuestion(
                f, QuizType.MASS_EXAM, 1, false, 1800, start, end);

        PrewarmPublicPayload prewarmPayload = new PrewarmPublicPayload(
                openExam.quiz().getId(),
                f.course().getId(),
                QuizType.MASS_EXAM,
                1800,
                start,
                end,
                false,
                false,
                null,
                List.of(new PrewarmPublicPayload.PrewarmQuestion(
                        openExam.question().getId(),
                        QuestionType.SINGLE_CHOICE,
                        "[PREWARMED] OOP có mấy tính chất?",
                        0,
                        BigDecimal.TEN,
                        List.of(
                                new PrewarmPublicPayload.PrewarmOption(openExam.correct().getId(), "4", 0),
                                new PrewarmPublicPayload.PrewarmOption(openExam.wrong().getId(), "2", 1)))));
        redis.opsForValue().set("exam:prewarm:" + openExam.quiz().getId(),
                mapper.writeValueAsString(prewarmPayload), Duration.ofHours(24));

        var started = quizAttemptService.startAttempt(openExam.quiz().getId(), f.student().getId(), "dev-mass", false, "1.2.3.4", "Chrome");
        assertEquals(QuizType.MASS_EXAM, started.quizType());
        assertEquals(30L, started.graceSeconds());
        assertEquals(end, started.endsAt());
        assertTrue(started.remainingSeconds() <= 600 && started.remainingSeconds() > 500);
        assertEquals("[PREWARMED] OOP có mấy tính chất?", started.questions().get(0).questionText());

        // Active exam lock contains MASS_EXAM and endTime + 30s
        String lockJson = redis.opsForValue().get(ActiveExamLockService.KEY_PREFIX + f.student().getId());
        assertNotNull(lockJson);
        assertTrue(lockJson.contains("MASS_EXAM"));
        assertTrue(lockJson.contains(end.plusSeconds(30).toString()));

        // 4. Draft sync monotonic merge by (questionId, clientSeq) via MockMvc
        Jwt decodedStudent = Jwt.withTokenValue("stu-token")
                .header("alg", "RS256")
                .subject(f.student().getId().toString())
                .claim("role", "STUDENT")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(900))
                .build();
        when(jwtDecoder.decode("stu-token")).thenReturn(decodedStudent);
        String bearer = "Bearer stu-token";

        SyncDraftRequest draftSeq2 = new SyncDraftRequest(Instant.now(), List.of(
                new DraftAnswerPayload(openExam.question().getId(), openExam.correct().getId(), null, null, null, Instant.now(), 2)));
        mvc.perform(put("/api/attempts/{id}/draft", started.attemptId())
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(draftSeq2)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.syncedCount").value(1));

        // Stale clientSeq=1 must NOT overwrite clientSeq=2
        SyncDraftRequest staleSeq1 = new SyncDraftRequest(Instant.now(), List.of(
                new DraftAnswerPayload(openExam.question().getId(), openExam.wrong().getId(), null, null, null, Instant.now(), 1)));
        mvc.perform(put("/api/attempts/{id}/draft", started.attemptId())
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(staleSeq1)))
                .andExpect(status().isOk());

        // Beyond T_end + 30s -> rejected
        SyncDraftRequest tooLate = new SyncDraftRequest(end.plusSeconds(45), List.of(
                new DraftAnswerPayload(openExam.question().getId(), openExam.wrong().getId(), null, null, null, end.plusSeconds(45), 3)));
        mvc.perform(put("/api/attempts/{id}/draft", started.attemptId())
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(tooLate)))
                .andExpect(status().isConflict());

        // Resume hydrates draftAnswers (with clientSeq=2 winning -> correct option!) even if past startTime + 15m
        jdbc.update("update quizzes set start_time = ? where id = ?",
                java.sql.Timestamp.from(now.minus(20, ChronoUnit.MINUTES)), openExam.quiz().getId());
        var resumed = quizAttemptService.startAttempt(openExam.quiz().getId(), f.student().getId(), "dev-mass", false, "1.2.3.4", "Chrome");
        assertEquals(started.attemptId(), resumed.attemptId());
        assertEquals(1, resumed.draftAnswers().size());
        assertEquals(2, resumed.draftAnswers().get(0).clientSeq());
        assertEquals(openExam.correct().getId(), resumed.draftAnswers().get(0).selectedOptionId());

        // 5. Submit MASS_EXAM -> 202 Accepted, Outbox fallback when RabbitMQ fails, status polling
        doThrow(new RuntimeException("RabbitMQ down"))
                .when(rabbitTemplate).convertAndSend(eq(MessagingConstants.EXCHANGE), eq(MessagingConstants.RK_EXAM_SUBMISSION), any(ExamSubmissionQueuedEvent.class));

        mvc.perform(post("/api/attempts/{id}/submit", started.attemptId())
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"answers\":[]}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.queued").value(true))
                .andExpect(jsonPath("$.status").value("QUEUED"));

        assertNull(redis.opsForValue().get(ActiveExamLockService.KEY_PREFIX + f.student().getId()));
        Integer outboxCount = jdbc.queryForObject(
                "select count(*) from outbox_events where aggregate_id = ? and event_type = ?",
                Integer.class, started.attemptId(), MessagingConstants.RK_EXAM_SUBMISSION);
        assertEquals(1, outboxCount);

        mvc.perform(get("/api/attempts/{id}/status", started.attemptId())
                        .header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.result").doesNotExist());

        // Simulate worker completing grading -> status endpoint returns GRADED + result
        new TransactionTemplate(txManager).executeWithoutResult(s -> {
            var att = quizAttempts.findById(started.attemptId()).orElseThrow();
            att.setStatus(QuizAttemptStatus.GRADED);
            quizAttempts.save(att);
            QuizResult qr = new QuizResult();
            qr.setAttempt(att);
            qr.setAutoScore(BigDecimal.TEN);
            qr.setFinalScore(BigDecimal.TEN);
            quizResults.save(qr);
        });
        mvc.perform(get("/api/attempts/{id}/status", started.attemptId())
                        .header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("GRADED"))
                .andExpect(jsonPath("$.result.score").value(10));

        // Cleanup
        reset(rabbitTemplate);
        redis.delete("exam:prewarm:" + openExam.quiz().getId());
        redis.delete("exam:draft:" + started.attemptId());
    }

    private User mkUser(String email, UserRole role) {
        User u = new User();
        u.setEmail(email); u.setRole(role); u.setRootAdmin(false); u.setAccountStatus(AccountStatus.ACTIVE);
        u = users.save(u);
        UserProfile p = new UserProfile(); p.setUser(u); p.setFullName(email); profiles.save(p);
        return u;
    }
}
