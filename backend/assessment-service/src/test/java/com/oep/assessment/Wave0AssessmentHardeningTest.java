package com.oep.assessment;

import com.oep.assessment.dto.*;
import com.oep.assessment.repository.*;
import com.oep.assessment.service.*;
import com.oep.coremodel.entity.assignment.Assignment;
import com.oep.coremodel.entity.course.*;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.identity.UserProfile;
import com.oep.coremodel.entity.quiz.*;
import com.oep.coremodel.entity.registration.CourseInviteCode;
import com.oep.coremodel.enums.*;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = {
        "oep.storage.endpoint=http://localhost:9000",
        "oep.storage.access-key=oep",
        "oep.storage.secret-key=oep_secret",
        "oep.storage.bucket=oep-content",
        "spring.rabbitmq.listener.simple.auto-startup=false"
})
@Testcontainers(disabledWithoutDocker = true)
class Wave0AssessmentHardeningTest {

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
    @Autowired CourseInstructorRepository courseInstructors;
    @Autowired EnrollmentRepository enrollments;
    @Autowired AssignmentRepository assignments;
    @Autowired QuizRepository quizzes;
    @Autowired QuestionOptionRepository options;
    @Autowired QuizQuestionRepository quizQuestions;
    @Autowired AssignmentSubmissionService submissionService;
    @Autowired TeacherGradingService gradingService;
    @Autowired QuizAttemptService quizAttemptService;
    @Autowired QuizGradingService quizGradingService;
    @Autowired AppealService appealService;
    @Autowired GradebookService gradebookService;
    @Autowired jakarta.persistence.EntityManager em;
    @Autowired org.springframework.transaction.PlatformTransactionManager txManager;

    private static User admin, gv1, gv2, student;
    private static Subject subject;
    private static Course course1, course2;
    private static boolean initialized;

    @BeforeEach
    void setup() {
        if (initialized) return;
        initialized = true;
        new org.springframework.transaction.support.TransactionTemplate(txManager).executeWithoutResult(s -> {
            admin = mkUser("admin@w0.local", UserRole.ADMIN, "Admin W0");
            gv1 = mkUser("gv1@w0.local", UserRole.INSTRUCTOR, "GV 1");
            gv2 = mkUser("gv2@w0.local", UserRole.INSTRUCTOR, "GV 2");
            student = mkUser("hv@w0.local", UserRole.STUDENT, "Hoc Vien Secret");

            subject = new Subject();
            subject.setName("Toan W0");
            em.persist(subject);

            course1 = mkCourse("Course 1", subject, admin);
            course2 = mkCourse("Course 2", subject, admin);
            assignGv(course1, gv1);
            assignGv(course2, gv2);

            enrollStudent(course1, student, admin);
        });
    }

    private User mkUser(String email, UserRole role, String name) {
        User u = new User();
        u.setEmail(email);
        u.setRole(role);
        u.setAccountStatus(AccountStatus.ACTIVE);
        u = users.save(u);
        UserProfile p = new UserProfile();
        p.setUser(u);
        p.setFullName(name);
        profiles.save(p);
        return u;
    }

    private Course mkCourse(String title, Subject sub, User creator) {
        Course c = new Course();
        c.setTitle(title);
        c.setSubject(sub);
        c.setCreatedBy(creator);
        c.setLifecycleStatus(CourseLifecycleStatus.PUBLISHED);
        return courses.save(c);
    }

    private void assignGv(Course c, User gv) {
        CourseInstructor ci = new CourseInstructor();
        ci.setId(new CourseInstructorId(c.getId(), gv.getId()));
        ci.setCourse(c);
        ci.setInstructor(gv);
        courseInstructors.save(ci);
    }

    private void enrollStudent(Course c, User st, User creator) {
        CourseInviteCode ic = new CourseInviteCode();
        ic.setCourse(c);
        ic.setCode("W0-" + UUID.randomUUID().toString().substring(0, 6));
        ic.setCreatedBy(creator);
        em.persist(ic);
        Enrollment e = new Enrollment();
        e.setCourse(c);
        e.setStudent(st);
        e.setInviteCode(ic);
        e.setStatus(EnrollmentStatus.ACTIVE);
        enrollments.save(e);
    }

    @Test
    void uploadVerifiesS3HeadObjectReturnsFileIdSupportsDownloadAndEnforcesBlindGrading() throws Exception {
        Assignment a = new Assignment();
        a.setCourse(course1);
        a.setCreatedBy(admin);
        a.setTitle("Essay Blind");
        a.setMaxSubmissions(1);
        a.setAllowText(true);
        a.setAllowFiles(true);
        a.setBlindGrading(true);
        a.setMaxScore(BigDecimal.TEN);
        a = assignments.save(a);

        byte[] pdfBytes = buildValidPdfBytes();
        var sub = submissionService.submitText(a.getId(), student.getId(), "Noi dung");
        var uploadUrl = submissionService.requestFileUploadUrl(sub.id(), student.getId(),
                new RequestFileUploadRequest("bai.pdf", "application/pdf", (long) pdfBytes.length));
        assertNotNull(uploadUrl.fileId());

        when(s3Client.headObject(any(HeadObjectRequest.class)))
                .thenReturn(HeadObjectResponse.builder().contentLength((long) pdfBytes.length).contentType("application/pdf").build());
        when(s3Client.getObject(any(GetObjectRequest.class)))
                .thenAnswer(inv -> new ResponseInputStream<>(
                        GetObjectResponse.builder().contentLength((long) pdfBytes.length).contentType("application/pdf").build(),
                        new ByteArrayInputStream(pdfBytes)));
        var completed = submissionService.completeFileUpload(
                uploadUrl.fileId(), student.getId(), new CompleteFileUploadRequest((long) pdfBytes.length));
        assertEquals(UploadStatus.AVAILABLE, completed.uploadStatus());
        assertTrue(completed.extractedWordCount() >= 50);
        assertTrue(completed.extractedCharCount() >= 300);
        assertNotNull(submissionService.getFileViewUrl(uploadUrl.fileId(), gv1.getId(), "INSTRUCTOR"));

        // Blind grading on pendingGrading
        var pending = gradebookService.pendingGrading(gv1.getId(), "INSTRUCTOR");
        assertTrue(pending.stream().anyMatch(p -> p.submissionId().equals(sub.id()) && p.anonymous() && p.studentEmail() == null));

        // Grade > maxScore fails; Grade valid succeeds
        assertThrows(BusinessException.class, () -> gradingService.grade(
                sub.id(), gv1.getId(), "INSTRUCTOR", new GradeSubmissionRequest(BigDecimal.valueOf(15), "Too high", 0L)));
        var graded = gradingService.grade(
                sub.id(), gv1.getId(), "INSTRUCTOR", new GradeSubmissionRequest(BigDecimal.valueOf(6), "OK", 0L));
        assertEquals(BigDecimal.valueOf(6), graded.score());

        // Appeal routed to gv2 (same Subject, different course) and triggers >15% admin alert on 9/10 (+30%)
        var appeal = appealService.create(student.getId(), new AppealDtos.CreateRequest("ASSIGNMENT_SUBMISSION", sub.id(), "Xin cham lai"));
        // gv1 (original grader) cannot resolve
        assertThrows(BusinessException.class, () -> appealService.resolve(
                appeal.id(), gv1.getId(), "INSTRUCTOR", new AppealDtos.ResolveRequest(true, "No", null)));
        // admin cannot fallback when gv2 exists in same Subject
        assertThrows(BusinessException.class, () -> appealService.resolve(
                appeal.id(), admin.getId(), "ADMIN", new AppealDtos.ResolveRequest(true, "Admin override", BigDecimal.valueOf(9))));
        // gv2 (same Subject) resolves
        var resolved = appealService.resolve(
                appeal.id(), gv2.getId(), "INSTRUCTOR", new AppealDtos.ResolveRequest(true, "Tang diem", BigDecimal.valueOf(9)));
        assertEquals("ACCEPTED", resolved.status());
        verify(notificationPublisher, atLeastOnce()).send(eq(admin.getId()), eq("APPEAL_HIGH_DELTA"), anyString(), anyString(), anyString(), any());
    }

    @Test
    void quizResumeMaxAttemptsOneAndBlockMcqScoreOverride() {
        Quiz q = new Quiz();
        q.setCourse(course1);
        q.setCreatedBy(admin);
        q.setTitle("MCQ Quiz");
        q.setMaxAttempts(1);
        q.setShowScore(false);
        q = quizzes.save(q);

        Question qu = new Question();
        qu.setQuestionType(QuestionType.SINGLE_CHOICE);
        qu.setQuestionText("2+2=?");
        new org.springframework.transaction.support.TransactionTemplate(txManager).executeWithoutResult(s -> em.persist(qu));

        QuestionOption o1 = new QuestionOption();
        o1.setQuestion(qu); o1.setOptionText("4"); o1.setCorrect(true); o1.setPosition(0);
        o1 = options.save(o1);
        QuestionOption o2 = new QuestionOption();
        o2.setQuestion(qu); o2.setOptionText("5"); o2.setCorrect(false); o2.setPosition(1);
        options.save(o2);

        QuizQuestion qq = new QuizQuestion();
        qq.setId(new QuizQuestionId(q.getId(), qu.getId()));
        qq.setQuiz(q); qq.setQuestion(qu); qq.setPoints(BigDecimal.TEN);
        quizQuestions.save(qq);

        var started = quizAttemptService.startAttempt(q.getId(), student.getId());
        var listDuring = quizAttemptService.listForCourse(course1.getId(), student.getId());
        UUID qId = q.getId();
        var item = listDuring.stream().filter(x -> x.id().equals(qId)).findFirst().orElseThrow();
        assertTrue(item.hasInProgress());
        assertTrue(item.canAttempt()); // ASSESS-11: can resume even when maxAttempts=1

        quizAttemptService.submitAttempt(started.attemptId(), student.getId(),
                new SubmitAttemptRequest(List.of(new SubmitAttemptRequest.AnswerInput(qu.getId(), List.of(o1.getId()), null))));

        // BUG-06 / GAP-08: cannot adjust pure MCQ quiz score
        BusinessException ex = assertThrows(BusinessException.class, () -> quizGradingService.adjustScore(
                started.attemptId(), gv1.getId(), "INSTRUCTOR",
                new QuizGradingDtos.AdjustScoreRequest(BigDecimal.ONE, "Manual override")));
        assertEquals(ErrorCode.FORBIDDEN, ex.getCode());
    }

    private static byte[] buildValidPdfBytes() throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 11);
                cs.newLineAtOffset(50, 720);
                for (int i = 1; i <= 10; i++) {
                    cs.showText("Paragraph " + i + " contains clear analytical reasoning and structured academic essay content.");
                    cs.newLineAtOffset(0, -16);
                }
                cs.endText();
            }
            doc.save(out);
            return out.toByteArray();
        }
    }
}
