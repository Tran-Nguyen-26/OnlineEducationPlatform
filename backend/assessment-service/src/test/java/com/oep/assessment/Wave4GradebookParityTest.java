package com.oep.assessment;

import com.oep.assessment.repository.*;
import com.oep.assessment.service.GradebookService;
import com.oep.assessment.service.NotificationPublisher;
import com.oep.coremodel.entity.assignment.Assignment;
import com.oep.coremodel.entity.assignment.AssignmentSubmission;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.course.Subject;
import com.oep.coremodel.entity.enrollment.CompletionWaiver;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.identity.UserProfile;
import com.oep.coremodel.entity.quiz.*;
import com.oep.coremodel.entity.registration.CourseInviteCode;
import com.oep.coremodel.enums.*;
import jakarta.persistence.EntityManager;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import software.amazon.awssdk.services.s3.S3Client;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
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
class Wave4GradebookParityTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.14");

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
    }

    @Autowired UserRepository users;
    @Autowired UserProfileRepository profiles;
    @Autowired CourseRepository courses;
    @Autowired EnrollmentRepository enrollments;
    @Autowired QuizRepository quizzes;
    @Autowired QuizQuestionRepository quizQuestions;
    @Autowired QuizAttemptRepository quizAttempts;
    @Autowired QuizAnswerRepository quizAnswers;
    @Autowired QuizResultRepository quizResults;
    @Autowired AssignmentRepository assignments;
    @Autowired AssignmentSubmissionRepository submissions;
    @Autowired CompletionWaiverRepository waivers;
    @Autowired GradebookService gradebookService;
    @Autowired EntityManager em;
    @Autowired PlatformTransactionManager txManager;

    private User mkUser(String prefix, UserRole role) {
        User u = new User();
        u.setEmail(prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@w4p.local");
        u.setRole(role);
        u.setAccountStatus(AccountStatus.ACTIVE);
        u = users.save(u);
        UserProfile p = new UserProfile();
        p.setUser(u);
        p.setFullName(prefix);
        profiles.save(p);
        return u;
    }

    @Test
    void queuedAndUngradedSubmittedAttemptsSetPendingAndWaivedItemsSkipPendingChecks() {
        record Fixture(User admin, User student, Course course, Enrollment enrollment,
                       Quiz massExam, QuizAttempt massAttempt, Quiz essayQuiz, Assignment assignment) {}
        Fixture f = new TransactionTemplate(txManager).execute(s -> {
            User admin = mkUser("adm-p", UserRole.ADMIN);
            User student = mkUser("stu-p", UserRole.STUDENT);
            Subject sub = new Subject();
            sub.setName("SubP-" + UUID.randomUUID());
            em.persist(sub);

            Course c = new Course();
            c.setSubject(sub);
            c.setTitle("Parity Course");
            c.setCreatedBy(admin);
            c.setLifecycleStatus(CourseLifecycleStatus.PUBLISHED);
            c.setPassingPercent(50);
            c = courses.save(c);

            CourseInviteCode ic = new CourseInviteCode();
            ic.setCourse(c);
            ic.setCode("W4P-" + UUID.randomUUID().toString().substring(0, 6));
            ic.setCreatedBy(admin);
            em.persist(ic);

            Enrollment en = new Enrollment();
            en.setCourse(c);
            en.setStudent(student);
            en.setInviteCode(ic);
            en.setStatus(EnrollmentStatus.ACTIVE);
            en = enrollments.save(en);

            Question mcQ = new Question();
            mcQ.setQuestionType(QuestionType.SINGLE_CHOICE);
            mcQ.setQuestionText("MC?");
            em.persist(mcQ);

            Question essayQ = new Question();
            essayQ.setQuestionType(QuestionType.ESSAY);
            essayQ.setQuestionText("Essay?");
            em.persist(essayQ);

            // Graded POST_TEST = 100%
            Quiz gradedPost = new Quiz();
            gradedPost.setCourse(c);
            gradedPost.setCreatedBy(admin);
            gradedPost.setTitle("Graded Post");
            gradedPost.setQuizType(QuizType.POST_TEST);
            gradedPost.setWeightPercent(new BigDecimal("100.00"));
            gradedPost = quizzes.save(gradedPost);
            QuizQuestion qqg = new QuizQuestion();
            qqg.setId(new QuizQuestionId(gradedPost.getId(), mcQ.getId()));
            qqg.setQuiz(gradedPost);
            qqg.setQuestion(mcQ);
            qqg.setPoints(BigDecimal.TEN);
            quizQuestions.save(qqg);
            QuizAttempt attG = new QuizAttempt();
            attG.setQuiz(gradedPost);
            attG.setEnrollment(en);
            attG.setAttemptNumber(1);
            attG.setStatus(QuizAttemptStatus.GRADED);
            attG.setSubmittedAt(Instant.now());
            attG = quizAttempts.save(attG);
            QuizResult resG = new QuizResult();
            resG.setAttempt(attG);
            resG.setAutoScore(BigDecimal.TEN);
            resG.setFinalScore(BigDecimal.TEN);
            quizResults.save(resG);

            // MASS_EXAM in QUEUED state (no QuizResult yet)
            Quiz massExam = new Quiz();
            massExam.setCourse(c);
            massExam.setCreatedBy(admin);
            massExam.setTitle("Mass Exam");
            massExam.setQuizType(QuizType.MASS_EXAM);
            massExam = quizzes.save(massExam);
            QuizQuestion qqm = new QuizQuestion();
            qqm.setId(new QuizQuestionId(massExam.getId(), mcQ.getId()));
            qqm.setQuiz(massExam);
            qqm.setQuestion(mcQ);
            qqm.setPoints(BigDecimal.TEN);
            quizQuestions.save(qqm);
            QuizAttempt massAtt = new QuizAttempt();
            massAtt.setQuiz(massExam);
            massAtt.setEnrollment(en);
            massAtt.setAttemptNumber(1);
            massAtt.setStatus(QuizAttemptStatus.QUEUED);
            massAtt.setQueuedAt(Instant.now());
            massAtt = quizAttempts.save(massAtt);

            // Waived quiz with ungraded essay answer
            Quiz essayQuiz = new Quiz();
            essayQuiz.setCourse(c);
            essayQuiz.setCreatedBy(admin);
            essayQuiz.setTitle("Waived Essay Quiz");
            essayQuiz.setQuizType(QuizType.POST_TEST);
            essayQuiz = quizzes.save(essayQuiz);
            QuizQuestion qqe = new QuizQuestion();
            qqe.setId(new QuizQuestionId(essayQuiz.getId(), essayQ.getId()));
            qqe.setQuiz(essayQuiz);
            qqe.setQuestion(essayQ);
            qqe.setPoints(BigDecimal.TEN);
            quizQuestions.save(qqe);
            QuizAttempt essayAtt = new QuizAttempt();
            essayAtt.setQuiz(essayQuiz);
            essayAtt.setEnrollment(en);
            essayAtt.setAttemptNumber(1);
            essayAtt.setStatus(QuizAttemptStatus.SUBMITTED);
            essayAtt.setSubmittedAt(Instant.now());
            essayAtt = quizAttempts.save(essayAtt);
            QuizAnswer ans = new QuizAnswer();
            ans.setAttempt(essayAtt);
            ans.setQuestion(essayQ);
            ans.setTextAnswer("Draft essay");
            ans.setAwardedScore(null);
            quizAnswers.save(ans);

            // Waived assignment with ungraded SUBMITTED submission
            Assignment asn = new Assignment();
            asn.setCourse(c);
            asn.setCreatedBy(admin);
            asn.setTitle("Waived Assignment");
            asn.setMaxScore(new BigDecimal("100.00"));
            asn = assignments.save(asn);
            AssignmentSubmission subEntity = new AssignmentSubmission();
            subEntity.setAssignment(asn);
            subEntity.setEnrollment(en);
            subEntity.setStatus(AssignmentStatus.SUBMITTED);
            subEntity.setSubmittedAt(Instant.now());
            submissions.save(subEntity);

            CompletionWaiver w1 = new CompletionWaiver();
            w1.setEnrollment(en);
            w1.setTargetType("QUIZ");
            w1.setTargetId(essayQuiz.getId());
            w1.setCreatedBy(admin);
            waivers.save(w1);

            CompletionWaiver w2 = new CompletionWaiver();
            w2.setEnrollment(en);
            w2.setTargetType("ASSIGNMENT");
            w2.setTargetId(asn.getId());
            w2.setCreatedBy(admin);
            waivers.save(w2);

            return new Fixture(admin, student, c, en, massExam, massAtt, essayQuiz, asn);
        });

        // 1. QUEUED attempt makes row.pending() == true and passed == false
        var gbQueued = gradebookService.gradebook(f.course().getId(), f.admin().getId(), "ADMIN");
        assertEquals(1, gbQueued.rows().size());
        var rowQueued = gbQueued.rows().getFirst();
        assertTrue(rowQueued.pending(), "QUEUED attempt must set pending=true");
        assertFalse(rowQueued.passed(), "pending=true must prevent passed=true");
        assertEquals("SUBMITTED", rowQueued.cells().get(f.massExam().getId()).status());

        // 2. AUTO_FINALIZED without QuizResult also keeps pending=true
        new TransactionTemplate(txManager).executeWithoutResult(s -> {
            QuizAttempt att = quizAttempts.findById(f.massAttempt().getId()).orElseThrow();
            att.setStatus(QuizAttemptStatus.AUTO_FINALIZED);
            quizAttempts.save(att);
        });
        var gbAutoFinalized = gradebookService.gradebook(f.course().getId(), f.admin().getId(), "ADMIN");
        assertTrue(gbAutoFinalized.rows().getFirst().pending(), "AUTO_FINALIZED without QuizResult must set pending=true");

        // 3. Once MASS_EXAM is waived (so only Graded Post 100% remains official, while essayQuiz & assignment are waived with ungraded work),
        //    pending MUST be false and passed MUST be true (100.0%).
        new TransactionTemplate(txManager).executeWithoutResult(s -> {
            CompletionWaiver w3 = new CompletionWaiver();
            w3.setEnrollment(f.enrollment());
            w3.setTargetType("QUIZ");
            w3.setTargetId(f.massExam().getId());
            w3.setCreatedBy(f.admin());
            waivers.save(w3);
        });
        var gbWaived = gradebookService.gradebook(f.course().getId(), f.admin().getId(), "ADMIN");
        var rowWaived = gbWaived.rows().getFirst();
        assertFalse(rowWaived.pending(), "Waived ungraded quiz/assignment must NOT set pending=true");
        assertEquals(100.0, rowWaived.finalPercent());
        assertTrue(rowWaived.passed());
    }
}
