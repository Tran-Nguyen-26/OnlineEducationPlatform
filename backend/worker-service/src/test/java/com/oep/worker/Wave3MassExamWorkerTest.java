package com.oep.worker;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.course.Subject;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.quiz.Question;
import com.oep.coremodel.entity.quiz.QuestionOption;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.entity.quiz.QuizAnswer;
import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.entity.quiz.QuizQuestion;
import com.oep.coremodel.entity.quiz.QuizQuestionId;
import com.oep.coremodel.entity.registration.CourseInviteCode;
import com.oep.coremodel.enums.AccountStatus;
import com.oep.coremodel.enums.CourseLifecycleStatus;
import com.oep.coremodel.enums.EnrollmentStatus;
import com.oep.coremodel.enums.QuestionType;
import com.oep.coremodel.enums.QuizAttemptStatus;
import com.oep.coremodel.enums.QuizType;
import com.oep.coremodel.enums.UserRole;
import com.oep.coremodel.event.ExamSubmissionQueuedEvent;
import com.oep.worker.listener.ExamSubmissionListener;
import com.oep.worker.repository.EnrollmentRepository;
import com.oep.worker.repository.QuestionOptionRepository;
import com.oep.worker.repository.QuizAnswerRepository;
import com.oep.worker.repository.QuizAttemptRepository;
import com.oep.worker.repository.QuizQuestionRepository;
import com.oep.worker.repository.QuizRepository;
import com.oep.worker.repository.QuizResultRepository;
import com.oep.worker.repository.UserRepository;
import com.oep.worker.scheduler.MassExamAutoFinalizeScheduler;
import jakarta.persistence.EntityManager;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "oep.storage.endpoint=http://localhost:9000",
        "oep.storage.access-key=oep",
        "oep.storage.secret-key=oep_secret",
        "oep.storage.bucket=oep-content",
        "spring.rabbitmq.listener.simple.auto-startup=false",
        "spring.task.scheduling.enabled=false"
})
@Testcontainers(disabledWithoutDocker = true)
class Wave3MassExamWorkerTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.14");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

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
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired UserRepository users;
    @Autowired QuizRepository quizzes;
    @Autowired QuizAttemptRepository attempts;
    @Autowired QuizAnswerRepository quizAnswers;
    @Autowired QuizResultRepository quizResults;
    @Autowired QuizQuestionRepository quizQuestions;
    @Autowired QuestionOptionRepository questionOptions;
    @Autowired EnrollmentRepository enrollments;
    @Autowired ExamSubmissionListener submissionListener;
    @Autowired MassExamAutoFinalizeScheduler autoFinalizeScheduler;
    @Autowired StringRedisTemplate redis;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired PlatformTransactionManager txManager;

    private record Fixture(User student1, User student2, Quiz expiredQuiz, Quiz activeQuiz,
                           Question q1, QuestionOption q1Correct, Question q2,
                           QuizAttempt queuedAttempt, QuizAttempt expiredInProgress, QuizAttempt graceInProgress) {}

    private Fixture setupFixture() {
        return new TransactionTemplate(txManager).execute(s -> {
            User admin = mkUser("adm-wk-" + UUID.randomUUID().toString().substring(0, 6) + "@w3.local", UserRole.ADMIN);
            User stu1 = mkUser("stu1-wk-" + UUID.randomUUID().toString().substring(0, 6) + "@w3.local", UserRole.STUDENT);
            User stu2 = mkUser("stu2-wk-" + UUID.randomUUID().toString().substring(0, 6) + "@w3.local", UserRole.STUDENT);

            Subject sub = new Subject();
            sub.setName("WkSub-" + UUID.randomUUID().toString().substring(0, 6));
            em.persist(sub);

            Course c = new Course();
            c.setTitle("Worker Mass Exam Course");
            c.setSubject(sub);
            c.setCreatedBy(admin);
            c.setLifecycleStatus(CourseLifecycleStatus.PUBLISHED);
            em.persist(c);

            CourseInviteCode ic = new CourseInviteCode();
            ic.setCourse(c);
            ic.setCode("WK-" + UUID.randomUUID().toString().substring(0, 6));
            ic.setCreatedBy(admin);
            em.persist(ic);

            Enrollment en1 = new Enrollment();
            en1.setCourse(c); en1.setStudent(stu1); en1.setInviteCode(ic); en1.setStatus(EnrollmentStatus.ACTIVE);
            en1 = enrollments.save(en1);

            Enrollment en2 = new Enrollment();
            en2.setCourse(c); en2.setStudent(stu2); en2.setInviteCode(ic); en2.setStatus(EnrollmentStatus.ACTIVE);
            en2 = enrollments.save(en2);

            Instant now = Instant.now();
            Quiz expiredQuiz = new Quiz();
            expiredQuiz.setCourse(c); expiredQuiz.setCreatedBy(admin);
            expiredQuiz.setTitle("Expired Mass Exam");
            expiredQuiz.setQuizType(QuizType.MASS_EXAM);
            expiredQuiz.setStartTime(now.minus(65, ChronoUnit.MINUTES));
            expiredQuiz.setEndTime(now.minus(5, ChronoUnit.MINUTES));
            expiredQuiz.setTimeLimitSeconds(3600);
            expiredQuiz = quizzes.save(expiredQuiz);

            Quiz activeQuiz = new Quiz();
            activeQuiz.setCourse(c); activeQuiz.setCreatedBy(admin);
            activeQuiz.setTitle("Grace Mass Exam");
            activeQuiz.setQuizType(QuizType.MASS_EXAM);
            activeQuiz.setStartTime(now.minus(30, ChronoUnit.MINUTES));
            activeQuiz.setEndTime(now.minusSeconds(10)); // still inside 30s grace!
            activeQuiz.setTimeLimitSeconds(1800);
            activeQuiz = quizzes.save(activeQuiz);

            Question q1 = new Question();
            q1.setQuestionType(QuestionType.SINGLE_CHOICE);
            q1.setQuestionText("2+2=?");
            em.persist(q1);
            QuestionOption q1Ok = new QuestionOption();
            q1Ok.setQuestion(q1); q1Ok.setOptionText("4"); q1Ok.setCorrect(true); q1Ok.setPosition(0);
            q1Ok = questionOptions.save(q1Ok);
            QuestionOption q1Bad = new QuestionOption();
            q1Bad.setQuestion(q1); q1Bad.setOptionText("3"); q1Bad.setCorrect(false); q1Bad.setPosition(1);
            questionOptions.save(q1Bad);

            Question q2 = new Question();
            q2.setQuestionType(QuestionType.KEYWORD_FILL);
            q2.setQuestionText("HTTP status for Accepted?");
            q2.setKeywordAnswer("202");
            em.persist(q2);

            for (Quiz qz : List.of(expiredQuiz, activeQuiz)) {
                QuizQuestion qq1 = new QuizQuestion();
                qq1.setId(new QuizQuestionId(qz.getId(), q1.getId()));
                qq1.setQuiz(qz); qq1.setQuestion(q1); qq1.setPosition(0); qq1.setPoints(BigDecimal.TEN);
                quizQuestions.save(qq1);

                QuizQuestion qq2 = new QuizQuestion();
                qq2.setId(new QuizQuestionId(qz.getId(), q2.getId()));
                qq2.setQuiz(qz); qq2.setQuestion(q2); qq2.setPosition(1); qq2.setPoints(BigDecimal.TEN);
                quizQuestions.save(qq2);
            }

            QuizAttempt queued = new QuizAttempt();
            queued.setQuiz(expiredQuiz); queued.setEnrollment(en1); queued.setAttemptNumber(1);
            queued.setStatus(QuizAttemptStatus.QUEUED);
            queued.setQueuedAt(now.minusSeconds(5));
            queued.setSubmittedAt(now.minusSeconds(5));
            queued = attempts.save(queued);

            QuizAttempt expiredInProg = new QuizAttempt();
            expiredInProg.setQuiz(expiredQuiz); expiredInProg.setEnrollment(en2); expiredInProg.setAttemptNumber(1);
            expiredInProg.setStatus(QuizAttemptStatus.IN_PROGRESS);
            expiredInProg.setStartedAt(now.minus(60, ChronoUnit.MINUTES));
            expiredInProg = attempts.save(expiredInProg);

            QuizAttempt graceInProg = new QuizAttempt();
            graceInProg.setQuiz(activeQuiz); graceInProg.setEnrollment(en1); graceInProg.setAttemptNumber(1);
            graceInProg.setStatus(QuizAttemptStatus.IN_PROGRESS);
            graceInProg.setStartedAt(now.minus(25, ChronoUnit.MINUTES));
            graceInProg = attempts.save(graceInProg);

            return new Fixture(stu1, stu2, expiredQuiz, activeQuiz, q1, q1Ok, q2, queued, expiredInProg, graceInProg);
        });
    }

    @Test
    void listenerGradesFromRedisDraftIdempotentlyAndSchedulerAutoFinalizesPastGrace() throws Exception {
        Fixture f = setupFixture();

        // Populate Redis draft & active_exam for queuedAttempt (stu1) with in-window timestamps (<= T_end)
        Instant inExamTs = f.expiredQuiz().getEndTime().minusSeconds(10);
        Map<UUID, ExamSubmissionListener.DraftAnswerEntry> draft1 = Map.of(
                f.q1().getId(), new ExamSubmissionListener.DraftAnswerEntry(
                        f.q1().getId(), f.q1Correct().getId(), null, null, null, inExamTs, 1),
                f.q2().getId(), new ExamSubmissionListener.DraftAnswerEntry(
                        f.q2().getId(), null, null, null, "202", inExamTs, 2));
        redis.opsForValue().set(ExamSubmissionListener.DRAFT_KEY_PREFIX + f.queuedAttempt().getId(),
                mapper.writeValueAsString(draft1), Duration.ofHours(24));
        redis.opsForValue().set(ExamSubmissionListener.ACTIVE_EXAM_KEY_PREFIX + f.student1().getId(),
                mapper.writeValueAsString(Map.of("attemptId", f.queuedAttempt().getId())), Duration.ofMinutes(10));

        // 1. Listener grades queued attempt -> GRADED, score = 20.00, deletes draft & lock
        ExamSubmissionQueuedEvent ev = new ExamSubmissionQueuedEvent(
                f.queuedAttempt().getId(), f.expiredQuiz().getId(), f.queuedAttempt().getEnrollment().getId(),
                Instant.now(), Instant.now(), false);
        submissionListener.onExamSubmission(ev);

        var graded = attempts.findById(f.queuedAttempt().getId()).orElseThrow();
        assertEquals(QuizAttemptStatus.GRADED, graded.getStatus());
        var res1 = quizResults.findByAttempt_Id(graded.getId()).orElseThrow();
        assertEquals(0, new BigDecimal("20.00").compareTo(res1.getFinalScore()));
        assertEquals(2, quizAnswers.findByAttempt_Id(graded.getId()).size());
        assertNull(redis.opsForValue().get(ExamSubmissionListener.DRAFT_KEY_PREFIX + f.queuedAttempt().getId()));
        assertNull(redis.opsForValue().get(ExamSubmissionListener.ACTIVE_EXAM_KEY_PREFIX + f.student1().getId()));

        // Re-delivery is idempotent no-op
        submissionListener.onExamSubmission(ev);
        assertEquals(2, quizAnswers.findByAttempt_Id(graded.getId()).size());

        // 2. AutoFinalizeScheduler sweeps expiredInProgress (past endTime + 30s), ignores graceInProgress (within 30s)
        Map<UUID, ExamSubmissionListener.DraftAnswerEntry> draft2 = Map.of(
                f.q1().getId(), new ExamSubmissionListener.DraftAnswerEntry(
                        f.q1().getId(), f.q1Correct().getId(), null, null, null, inExamTs, 1));
        redis.opsForValue().set(ExamSubmissionListener.DRAFT_KEY_PREFIX + f.expiredInProgress().getId(),
                mapper.writeValueAsString(draft2), Duration.ofHours(24));
        redis.opsForValue().set(ExamSubmissionListener.ACTIVE_EXAM_KEY_PREFIX + f.student2().getId(),
                mapper.writeValueAsString(Map.of("attemptId", f.expiredInProgress().getId())), Duration.ofMinutes(10));

        jdbc.update("delete from shedlock where name = 'massExamAutoFinalize'");
        autoFinalizeScheduler.sweep();

        var autoFin = attempts.findById(f.expiredInProgress().getId()).orElseThrow();
        assertEquals(QuizAttemptStatus.AUTO_FINALIZED, autoFin.getStatus());
        var res2 = quizResults.findByAttempt_Id(autoFin.getId()).orElseThrow();
        assertEquals(0, new BigDecimal("10.00").compareTo(res2.getFinalScore()));
        assertNull(redis.opsForValue().get(ExamSubmissionListener.DRAFT_KEY_PREFIX + f.expiredInProgress().getId()));
        assertNull(redis.opsForValue().get(ExamSubmissionListener.ACTIVE_EXAM_KEY_PREFIX + f.student2().getId()));

        // graceInProgress must still be IN_PROGRESS
        var stillInProg = attempts.findById(f.graceInProgress().getId()).orElseThrow();
        assertEquals(QuizAttemptStatus.IN_PROGRESS, stillInProg.getStatus());

        // Cleanup
        redis.delete(ExamSubmissionListener.DRAFT_KEY_PREFIX + f.graceInProgress().getId());
    }

    private User mkUser(String email, UserRole role) {
        User u = new User();
        u.setEmail(email); u.setRole(role); u.setRootAdmin(false); u.setAccountStatus(AccountStatus.ACTIVE);
        return users.save(u);
    }
}
