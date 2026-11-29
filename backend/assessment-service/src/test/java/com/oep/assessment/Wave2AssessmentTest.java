package com.oep.assessment;

import com.oep.assessment.controller.AssignmentRubricReadController;
import com.oep.assessment.dto.CompleteFileUploadRequest;
import com.oep.assessment.dto.RequestFileUploadRequest;
import com.oep.assessment.dto.RubricCriterionResponse;
import com.oep.assessment.dto.SubmitAttemptRequest;
import com.oep.assessment.repository.*;
import com.oep.assessment.service.*;
import com.oep.coremodel.entity.assignment.*;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.course.CourseInstructor;
import com.oep.coremodel.entity.course.CourseInstructorId;
import com.oep.coremodel.entity.course.Subject;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.identity.UserProfile;
import com.oep.coremodel.entity.quiz.*;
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
import org.springframework.security.oauth2.jwt.Jwt;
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
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
class Wave2AssessmentTest {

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
    @Autowired CourseInstructorRepository courseInstructors;
    @Autowired EnrollmentRepository enrollments;
    @Autowired QuizRepository quizzes;
    @Autowired QuestionOptionRepository options;
    @Autowired QuizQuestionRepository quizQuestions;
    @Autowired QuizAttemptRepository quizAttempts;
    @Autowired AssignmentRepository assignments;
    @Autowired AssignmentSubmissionRepository submissions;
    @Autowired SubmissionFileRepository submissionFiles;
    @Autowired AssignmentGradeRepository assignmentGrades;
    @Autowired QuizAttemptService quizAttemptService;
    @Autowired AssignmentSubmissionService submissionService;
    @Autowired GradebookService gradebookService;
    @Autowired AssignmentRubricReadController rubricReadController;
    @Autowired StringRedisTemplate redis;
    @Autowired jakarta.persistence.EntityManager em;
    @Autowired PlatformTransactionManager txManager;

    private User mkUser(String prefix, UserRole role) {
        User u = new User();
        u.setEmail(prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@w2a.local");
        u.setRole(role);
        u.setAccountStatus(AccountStatus.ACTIVE);
        u = users.save(u);
        UserProfile p = new UserProfile();
        p.setUser(u);
        p.setFullName(prefix);
        profiles.save(p);
        return u;
    }

    private static Jwt jwtFor(User u) {
        return Jwt.withTokenValue("tok")
                .header("alg", "none")
                .subject(u.getId().toString())
                .claim("role", u.getRole().name())
                .build();
    }

    @Test
    void activeExamLockUsesRealQuizTypeAndArchivedAllowsMiniQuizOnly() {
        record Fixture(User student, Course course, Quiz miniQuiz, Quiz massExam, Quiz preTest,
                       QuestionOption miniOpt, QuestionOption massOpt, Assignment assignment, SubmissionFile pendingFile) {}
        Fixture f = new TransactionTemplate(txManager).execute(s -> {
            User admin = mkUser("adm-q", UserRole.ADMIN);
            User student = mkUser("stu-q", UserRole.STUDENT);
            Subject sub = new Subject(); sub.setName("SubQ-" + UUID.randomUUID()); em.persist(sub);
            Course c = new Course(); c.setSubject(sub); c.setTitle("CQ"); c.setCreatedBy(admin);
            c.setLifecycleStatus(CourseLifecycleStatus.PUBLISHED);
            c = courses.save(c);

            CourseInviteCode ic = new CourseInviteCode();
            ic.setCourse(c); ic.setCode("W2Q-" + UUID.randomUUID().toString().substring(0, 6)); ic.setCreatedBy(admin);
            em.persist(ic);

            Enrollment en = new Enrollment();
            en.setCourse(c); en.setStudent(student); en.setInviteCode(ic);
            en.setStatus(EnrollmentStatus.ACTIVE);
            en.setAccessExpiresAt(Instant.now().plus(10, ChronoUnit.DAYS));
            en = enrollments.save(en);

            Quiz massExam = new Quiz();
            massExam.setCourse(c); massExam.setCreatedBy(admin); massExam.setTitle("Final Exam");
            massExam.setQuizType(QuizType.MASS_EXAM); massExam.setTimeLimitSeconds(600);
            massExam = quizzes.save(massExam);

            Question qm = new Question(); qm.setQuestionType(QuestionType.SINGLE_CHOICE); qm.setQuestionText("M?"); em.persist(qm);
            QuestionOption mo = new QuestionOption(); mo.setQuestion(qm); mo.setOptionText("Y"); mo.setCorrect(true); mo.setPosition(0);
            mo = options.save(mo);
            QuizQuestion qqm = new QuizQuestion(); qqm.setId(new QuizQuestionId(massExam.getId(), qm.getId()));
            qqm.setQuiz(massExam); qqm.setQuestion(qm); qqm.setPoints(BigDecimal.TEN); quizQuestions.save(qqm);

            Quiz miniQuiz = new Quiz();
            miniQuiz.setCourse(c); miniQuiz.setCreatedBy(admin); miniQuiz.setTitle("Mini Quiz");
            miniQuiz.setQuizType(QuizType.MINI_QUIZ);
            miniQuiz = quizzes.save(miniQuiz);
            QuizQuestion qqMini = new QuizQuestion(); qqMini.setId(new QuizQuestionId(miniQuiz.getId(), qm.getId()));
            qqMini.setQuiz(miniQuiz); qqMini.setQuestion(qm); qqMini.setPoints(BigDecimal.TEN); quizQuestions.save(qqMini);

            Quiz preTest = new Quiz();
            preTest.setCourse(c); preTest.setCreatedBy(admin); preTest.setTitle("Pre Test");
            preTest.setQuizType(QuizType.PRE_TEST);
            preTest = quizzes.save(preTest);
            QuizQuestion qqPre = new QuizQuestion(); qqPre.setId(new QuizQuestionId(preTest.getId(), qm.getId()));
            qqPre.setQuiz(preTest); qqPre.setQuestion(qm); qqPre.setPoints(BigDecimal.TEN); quizQuestions.save(qqPre);

            Assignment asn = new Assignment();
            asn.setCourse(c); asn.setCreatedBy(admin); asn.setTitle("HW"); asn.setAllowText(true); asn.setAllowFiles(true);
            asn = assignments.save(asn);
            AssignmentSubmission subEntity = new AssignmentSubmission();
            subEntity.setAssignment(asn); subEntity.setEnrollment(en); subEntity.setSubmissionCount(1);
            subEntity.setStatus(AssignmentStatus.SUBMITTED); subEntity.setSubmittedAt(Instant.now());
            subEntity = submissions.save(subEntity);
            SubmissionFile sf = new SubmissionFile();
            sf.setSubmission(subEntity); sf.setObjectKey("k"); sf.setFileName("a.pdf"); sf.setFileType("application/pdf");
            sf.setUploadStatus(UploadStatus.PENDING);
            sf = submissionFiles.save(sf);

            return new Fixture(student, c, miniQuiz, massExam, preTest, mo, mo, asn, sf);
        });

        // Start timed MASS_EXAM while ACTIVE -> Redis lock contains real quizType "MASS_EXAM"
        var startedMass = quizAttemptService.startAttempt(f.massExam().getId(), f.student().getId(), "dev-1", false, "1.1.1.1", "UA");
        String lockJson = redis.opsForValue().get(ActiveExamLockService.KEY_PREFIX + f.student().getId());
        assertNotNull(lockJson);
        assertTrue(lockJson.contains("\"quizType\":\"MASS_EXAM\""));
        quizAttemptService.submitAttempt(startedMass.attemptId(), f.student().getId(),
                new SubmitAttemptRequest(List.of()));

        // Transition enrollment to ARCHIVED_STATIC
        new TransactionTemplate(txManager).executeWithoutResult(s -> {
            Enrollment en = enrollments.findByCourseIdAndStudentId(f.course().getId(), f.student().getId()).orElseThrow();
            en.setStatus(EnrollmentStatus.ARCHIVED_STATIC);
            en.setArchivedAt(Instant.now());
            enrollments.save(en);
        });

        // Quiz list shows canAttempt=true ONLY for MINI_QUIZ
        var quizList = quizAttemptService.listForCourse(f.course().getId(), f.student().getId());
        assertTrue(quizList.stream().filter(q -> q.id().equals(f.miniQuiz().getId())).findFirst().orElseThrow().canAttempt());
        assertFalse(quizList.stream().filter(q -> q.id().equals(f.massExam().getId())).findFirst().orElseThrow().canAttempt());
        assertFalse(quizList.stream().filter(q -> q.id().equals(f.preTest().getId())).findFirst().orElseThrow().canAttempt());

        // Read/list/review allowed for ARCHIVED_STATIC even on MASS_EXAM
        assertEquals(1, quizAttemptService.listMyAttempts(f.massExam().getId(), f.student().getId()).size());
        assertNotNull(quizAttemptService.review(startedMass.attemptId(), f.student().getId()));

        // MINI_QUIZ start & submit succeed for ARCHIVED_STATIC
        var miniStart = quizAttemptService.startAttempt(f.miniQuiz().getId(), f.student().getId());
        var miniRes = quizAttemptService.submitAttempt(miniStart.attemptId(), f.student().getId(),
                new SubmitAttemptRequest(List.of(new SubmitAttemptRequest.AnswerInput(
                        miniStart.questions().getFirst().questionId(), List.of(f.miniOpt().getId()), null))));
        assertEquals(new BigDecimal("10.00"), miniRes.score());

        // PRE_TEST and MASS_EXAM blocked with ACCESS_EXPIRED
        assertEquals(ErrorCode.ACCESS_EXPIRED, assertThrows(BusinessException.class,
                () -> quizAttemptService.startAttempt(f.preTest().getId(), f.student().getId())).getCode());
        assertEquals(ErrorCode.ACCESS_EXPIRED, assertThrows(BusinessException.class,
                () -> quizAttemptService.startAttempt(f.massExam().getId(), f.student().getId())).getCode());

        // Assignments read-only for ARCHIVED_STATIC: list & my-submission succeed, canSubmit=false, all 3 mutations blocked
        var asnList = submissionService.listForCourse(f.course().getId(), f.student().getId());
        assertFalse(asnList.getFirst().canSubmit());
        assertTrue(submissionService.getMySubmission(f.assignment().getId(), f.student().getId()).isPresent());

        UUID subId = submissionService.getMySubmission(f.assignment().getId(), f.student().getId()).orElseThrow().id();
        assertEquals(ErrorCode.ACCESS_EXPIRED, assertThrows(BusinessException.class,
                () -> submissionService.submitText(f.assignment().getId(), f.student().getId(), "resubmit")).getCode());
        assertEquals(ErrorCode.ACCESS_EXPIRED, assertThrows(BusinessException.class,
                () -> submissionService.requestFileUploadUrl(subId, f.student().getId(),
                        new RequestFileUploadRequest("b.pdf", "application/pdf", 1024L))).getCode());
        assertEquals(ErrorCode.ACCESS_EXPIRED, assertThrows(BusinessException.class,
                () -> submissionService.completeFileUpload(f.pendingFile().getId(), f.student().getId(),
                        new CompleteFileUploadRequest(1024L))).getCode());
    }

    @Test
    void gradebookIncludesArchivedStaticExcludesPreAndMiniUsesWeightedAndRubricReadAuth() {
        record Fixture(User admin, User gv, User otherGv, User student, User outsider, Course course, Assignment asn) {}
        Fixture f = new TransactionTemplate(txManager).execute(s -> {
            User admin = mkUser("adm-gb", UserRole.ADMIN);
            User gv = mkUser("gv-gb", UserRole.INSTRUCTOR);
            User otherGv = mkUser("gv2-gb", UserRole.INSTRUCTOR);
            User student = mkUser("stu-gb", UserRole.STUDENT);
            User outsider = mkUser("out-gb", UserRole.STUDENT);

            Subject sub = new Subject(); sub.setName("SubGB-" + UUID.randomUUID()); em.persist(sub);
            Course c = new Course(); c.setSubject(sub); c.setTitle("CGB"); c.setCreatedBy(admin);
            c.setLifecycleStatus(CourseLifecycleStatus.PUBLISHED);
            c = courses.save(c);

            CourseInstructor ci = new CourseInstructor();
            ci.setId(new CourseInstructorId(c.getId(), gv.getId()));
            ci.setCourse(c); ci.setInstructor(gv); courseInstructors.save(ci);

            CourseInviteCode ic = new CourseInviteCode();
            ic.setCourse(c); ic.setCode("W2G-" + UUID.randomUUID().toString().substring(0, 6)); ic.setCreatedBy(admin);
            em.persist(ic);

            Enrollment en = new Enrollment();
            en.setCourse(c); en.setStudent(student); en.setInviteCode(ic); en.setStatus(EnrollmentStatus.ARCHIVED_STATIC);
            en.setArchivedAt(Instant.now());
            en = enrollments.save(en);

            Question q = new Question(); q.setQuestionType(QuestionType.SINGLE_CHOICE); q.setQuestionText("Q?"); em.persist(q);

            // PRE_TEST = 100%, MINI_QUIZ = 0% (both excluded), POST_TEST (weight 60) = 80%, Assignment (weight 40) = 50%
            Quiz pre = new Quiz(); pre.setCourse(c); pre.setCreatedBy(admin); pre.setTitle("Pre"); pre.setQuizType(QuizType.PRE_TEST);
            pre = quizzes.save(pre);
            QuizQuestion qqp = new QuizQuestion(); qqp.setId(new QuizQuestionId(pre.getId(), q.getId()));
            qqp.setQuiz(pre); qqp.setQuestion(q); qqp.setPoints(BigDecimal.TEN); quizQuestions.save(qqp);
            QuizAttempt ap = new QuizAttempt(); ap.setQuiz(pre); ap.setEnrollment(en); ap.setAttemptNumber(1);
            ap.setStatus(QuizAttemptStatus.SUBMITTED); ap.setSubmittedAt(Instant.now()); ap = quizAttempts.save(ap);
            QuizResult rp = new QuizResult(); rp.setAttempt(ap); rp.setAutoScore(BigDecimal.TEN); rp.setFinalScore(BigDecimal.TEN); em.persist(rp);

            Quiz mini = new Quiz(); mini.setCourse(c); mini.setCreatedBy(admin); mini.setTitle("Mini"); mini.setQuizType(QuizType.MINI_QUIZ);
            mini = quizzes.save(mini);
            QuizQuestion qqm = new QuizQuestion(); qqm.setId(new QuizQuestionId(mini.getId(), q.getId()));
            qqm.setQuiz(mini); qqm.setQuestion(q); qqm.setPoints(BigDecimal.TEN); quizQuestions.save(qqm);

            Quiz post = new Quiz(); post.setCourse(c); post.setCreatedBy(admin); post.setTitle("Post");
            post.setQuizType(QuizType.POST_TEST); post.setWeightPercent(new BigDecimal("60.00"));
            post = quizzes.save(post);
            QuizQuestion qqPost = new QuizQuestion(); qqPost.setId(new QuizQuestionId(post.getId(), q.getId()));
            qqPost.setQuiz(post); qqPost.setQuestion(q); qqPost.setPoints(BigDecimal.TEN); quizQuestions.save(qqPost);
            QuizAttempt aPost = new QuizAttempt(); aPost.setQuiz(post); aPost.setEnrollment(en); aPost.setAttemptNumber(1);
            aPost.setStatus(QuizAttemptStatus.SUBMITTED); aPost.setSubmittedAt(Instant.now()); aPost = quizAttempts.save(aPost);
            QuizResult rPost = new QuizResult(); rPost.setAttempt(aPost);
            rPost.setAutoScore(new BigDecimal("8.00")); rPost.setFinalScore(new BigDecimal("8.00")); em.persist(rPost);

            Assignment asn = new Assignment(); asn.setCourse(c); asn.setCreatedBy(admin); asn.setTitle("Asn");
            asn.setMaxScore(new BigDecimal("100.00")); asn.setWeightPercent(new BigDecimal("40.00"));
            asn = assignments.save(asn);
            AssignmentSubmission subEntity = new AssignmentSubmission();
            subEntity.setAssignment(asn); subEntity.setEnrollment(en); subEntity.setStatus(AssignmentStatus.GRADED);
            subEntity.setSubmittedAt(Instant.now()); subEntity = submissions.save(subEntity);
            AssignmentGrade gr = new AssignmentGrade();
            gr.setSubmission(subEntity); gr.setScore(new BigDecimal("50.00")); gr.setGradedBy(admin);
            assignmentGrades.save(gr);

            AssignmentRubricCriterion cr = new AssignmentRubricCriterion();
            cr.setAssignment(asn); cr.setTitle("Structure"); cr.setMaxPoints(new BigDecimal("50.00")); cr.setPosition(0);
            em.persist(cr);

            return new Fixture(admin, gv, otherGv, student, outsider, c, asn);
        });

        var gb = gradebookService.gradebook(f.course().getId(), f.gv().getId(), "INSTRUCTOR");
        assertEquals(1, gb.rows().size());
        var row = gb.rows().getFirst();
        assertEquals("ARCHIVED_STATIC", row.enrollmentStatus());
        assertEquals(68.0, row.finalPercent());

        // Rubric read authorization
        List<RubricCriterionResponse> gvRubric = rubricReadController.getRubric(jwtFor(f.gv()), f.asn().getId());
        assertEquals(1, gvRubric.size());
        assertEquals("Structure", gvRubric.getFirst().title());
        assertEquals(1, rubricReadController.getRubric(jwtFor(f.student()), f.asn().getId()).size());
        assertEquals(1, rubricReadController.getRubric(jwtFor(f.admin()), f.asn().getId()).size());
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(BusinessException.class,
                () -> rubricReadController.getRubric(jwtFor(f.otherGv()), f.asn().getId())).getCode());
        assertEquals(ErrorCode.NOT_ENROLLED, assertThrows(BusinessException.class,
                () -> rubricReadController.getRubric(jwtFor(f.outsider()), f.asn().getId())).getCode());
    }
}
