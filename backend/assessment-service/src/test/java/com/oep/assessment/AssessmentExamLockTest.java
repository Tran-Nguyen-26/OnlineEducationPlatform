package com.oep.assessment;

import com.oep.assessment.dto.SubmitAttemptRequest;
import com.oep.assessment.repository.*;
import com.oep.assessment.service.ActiveExamLockService;
import com.oep.assessment.service.NotificationPublisher;
import com.oep.assessment.service.QuizAttemptService;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.course.Subject;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.identity.UserProfile;
import com.oep.coremodel.entity.quiz.Question;
import com.oep.coremodel.entity.quiz.QuestionOption;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.entity.quiz.QuizQuestion;
import com.oep.coremodel.entity.quiz.QuizQuestionId;
import com.oep.coremodel.entity.registration.CourseInviteCode;
import com.oep.coremodel.enums.*;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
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
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "oep.storage.endpoint=http://localhost:9000",
        "oep.storage.access-key=oep",
        "oep.storage.secret-key=oep_secret",
        "oep.storage.bucket=oep-content",
        "spring.rabbitmq.listener.simple.auto-startup=false"
})
@Testcontainers(disabledWithoutDocker = true)
class AssessmentExamLockTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.14");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @MockBean private JwtDecoder jwtDecoder;
    @MockBean private S3Client s3Client;
    @MockBean private NotificationPublisher notificationPublisher;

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

    @Autowired UserRepository users;
    @Autowired UserProfileRepository profiles;
    @Autowired CourseRepository courses;
    @Autowired EnrollmentRepository enrollments;
    @Autowired QuizRepository quizzes;
    @Autowired QuestionOptionRepository options;
    @Autowired QuizQuestionRepository quizQuestions;
    @Autowired QuizAttemptService quizAttemptService;
    @Autowired StringRedisTemplate redis;
    @Autowired JdbcTemplate jdbc;
    @Autowired jakarta.persistence.EntityManager em;
    @Autowired PlatformTransactionManager txManager;

    @Test
    void timedQuizWritesHandoversAndDeletesRedisExamLock() {
        record Fixture(User student, Quiz quiz, Question question, QuestionOption opt) {}
        Fixture f = new TransactionTemplate(txManager).execute(s -> {
            User admin = mkUser("adm-ex@w1.local", UserRole.ADMIN, true);
            User student = mkUser("stu-ex@w1.local", UserRole.STUDENT, false);
            Subject sub = new Subject();
            sub.setName("ExamLockSub");
            em.persist(sub);
            Course c = new Course();
            c.setTitle("Exam Lock Course");
            c.setSubject(sub);
            c.setCreatedBy(admin);
            c.setLifecycleStatus(CourseLifecycleStatus.PUBLISHED);
            c = courses.save(c);

            CourseInviteCode ic = new CourseInviteCode();
            ic.setCourse(c);
            ic.setCode("EX-" + UUID.randomUUID().toString().substring(0, 6));
            ic.setCreatedBy(admin);
            em.persist(ic);
            Enrollment e = new Enrollment();
            e.setCourse(c);
            e.setStudent(student);
            e.setInviteCode(ic);
            e.setStatus(EnrollmentStatus.ACTIVE);
            enrollments.save(e);

            Quiz q = new Quiz();
            q.setCourse(c);
            q.setCreatedBy(admin);
            q.setTitle("Timed Exam");
            q.setTimeLimitSeconds(600);
            q.setMaxAttempts(1);
            q = quizzes.save(q);

            Question qu = new Question();
            qu.setQuestionType(QuestionType.SINGLE_CHOICE);
            qu.setQuestionText("1+1=?");
            em.persist(qu);
            QuestionOption o = new QuestionOption();
            o.setQuestion(qu); o.setOptionText("2"); o.setCorrect(true); o.setPosition(0);
            o = options.save(o);

            QuizQuestion qq = new QuizQuestion();
            qq.setId(new QuizQuestionId(q.getId(), qu.getId()));
            qq.setQuiz(q); qq.setQuestion(qu); qq.setPoints(BigDecimal.TEN);
            quizQuestions.save(qq);
            return new Fixture(student, q, qu, o);
        });

        String key = ActiveExamLockService.KEY_PREFIX + f.student().getId();
        var started = quizAttemptService.startAttempt(f.quiz().getId(), f.student().getId(), "dev-A", false, "10.1.1.1", "Chrome");
        String lockJson = redis.opsForValue().get(key);
        assertNotNull(lockJson);
        assertTrue(lockJson.contains("dev-A"));

        // Second device blocked until confirmHandover=true
        var blocked = assertThrows(BusinessException.class, () ->
                quizAttemptService.startAttempt(f.quiz().getId(), f.student().getId(), "dev-B", false, "10.2.2.2", "Firefox"));
        assertEquals(ErrorCode.EXAM_LOCKED_OTHER_DEVICE, blocked.getCode());

        // Handover succeeds and updates Redis lock + AuditLog
        quizAttemptService.startAttempt(f.quiz().getId(), f.student().getId(), "dev-B", true, "10.2.2.2", "Firefox");
        assertTrue(redis.opsForValue().get(key).contains("dev-B"));
        Integer auditCount = jdbc.queryForObject(
                "select count(*) from audit_logs where actor_id = ? and action = 'DEVICE_HANDOVER'",
                Integer.class, f.student().getId());
        assertEquals(1, auditCount);

        // Submit releases active_exam lock immediately
        quizAttemptService.submitAttempt(started.attemptId(), f.student().getId(),
                new SubmitAttemptRequest(List.of(new SubmitAttemptRequest.AnswerInput(f.question().getId(), List.of(f.opt().getId()), null))));
        assertNull(redis.opsForValue().get(key));
    }

    private User mkUser(String email, UserRole role, boolean root) {
        User u = new User();
        u.setEmail(email); u.setRole(role); u.setRootAdmin(root); u.setAccountStatus(AccountStatus.ACTIVE);
        u = users.save(u);
        UserProfile p = new UserProfile(); p.setUser(u); p.setFullName(email); profiles.save(p);
        return u;
    }
}
