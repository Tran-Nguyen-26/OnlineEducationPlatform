package com.oep.assessment;

import com.oep.assessment.controller.AssignmentRubricReadController;
import com.oep.assessment.dto.*;
import com.oep.assessment.repository.*;
import com.oep.assessment.scheduler.ClaimExpiryScheduler;
import com.oep.assessment.service.*;
import com.oep.coremodel.entity.assignment.*;
import com.oep.coremodel.entity.course.*;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.identity.UserProfile;
import com.oep.coremodel.entity.registration.CourseInviteCode;
import com.oep.coremodel.enums.*;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = {
        "oep.storage.endpoint=http://localhost:9000",
        "oep.storage.access-key=oep",
        "oep.storage.secret-key=oep_secret",
        "oep.storage.bucket=oep-content",
        "spring.rabbitmq.listener.simple.auto-startup=false"
})
@Testcontainers(disabledWithoutDocker = true)
class Wave3EssayClaimAppealTest {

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
    @Autowired AssignmentSubmissionRepository submissions;
    @Autowired AssignmentRubricCriterionRepository rubricCriteria;
    @Autowired AssignmentGradeRepository assignmentGrades;
    @Autowired AssignmentGradeRubricScoreRepository gradeRubricScores;
    @Autowired AssignmentSubmissionService submissionService;
    @Autowired TeacherGradingService gradingService;
    @Autowired GradebookService gradebookService;
    @Autowired AppealService appealService;
    @Autowired AssignmentRubricReadController rubricReadController;
    @Autowired ClaimExpiryScheduler claimExpiryScheduler;
    @Autowired EssayDocumentValidator essayDocumentValidator;
    @Autowired JdbcTemplate jdbc;
    @Autowired jakarta.persistence.EntityManager em;
    @Autowired PlatformTransactionManager txManager;

    private User rootAdmin, ordinaryAdmin, gv1, gv2, gvCoTeacher, otherSubjectGv, student;
    private Subject subjectA, subjectB;
    private Course courseA1, courseA2, courseB1;

    @BeforeEach
    void setupFixture() {
        reset(notificationPublisher, s3Client);
        new TransactionTemplate(txManager).executeWithoutResult(s -> {
            String tag = UUID.randomUUID().toString().substring(0, 8);
            rootAdmin = users.findByRole(UserRole.ADMIN).stream()
                    .filter(User::isRootAdmin)
                    .findFirst()
                    .orElseGet(() -> mkUser("root-" + tag + "@w3.local", UserRole.ADMIN, true, "Root W3"));
            ordinaryAdmin = mkUser("adm-" + tag + "@w3.local", UserRole.ADMIN, false, "Ordinary W3");
            gv1 = mkUser("gv1-" + tag + "@w3.local", UserRole.INSTRUCTOR, false, "GV Mot");
            gv2 = mkUser("gv2-" + tag + "@w3.local", UserRole.INSTRUCTOR, false, "GV Hai");
            gvCoTeacher = mkUser("gvco-" + tag + "@w3.local", UserRole.INSTRUCTOR, false, "GV Co");
            otherSubjectGv = mkUser("gvb-" + tag + "@w3.local", UserRole.INSTRUCTOR, false, "GV Khac Mon");
            student = mkUser("stu-" + tag + "@w3.local", UserRole.STUDENT, false, "Hoc Vien W3");

            subjectA = new Subject();
            subjectA.setName("Van-" + tag);
            em.persist(subjectA);

            subjectB = new Subject();
            subjectB.setName("Su-" + tag);
            em.persist(subjectB);

            courseA1 = mkCourse("Course A1", subjectA, rootAdmin);
            courseA2 = mkCourse("Course A2", subjectA, rootAdmin);
            courseB1 = mkCourse("Course B1", subjectB, rootAdmin);

            assignGv(courseA1, gv1);
            assignGv(courseA1, gvCoTeacher);
            assignGv(courseA2, gv2);
            assignGv(courseB1, otherSubjectGv);

            enrollStudent(courseA1, student, rootAdmin);
        });
    }

    @Test
    void validatesPdfAndDocxDocumentsAndDeletesInvalidUploadsFromS3() throws Exception {
        Assignment a = new TransactionTemplate(txManager).execute(s -> {
            Assignment asn = new Assignment();
            asn.setCourse(courseA1);
            asn.setCreatedBy(rootAdmin);
            asn.setTitle("Essay Upload Validation");
            asn.setMaxSubmissions(2);
            asn.setAllowText(true);
            asn.setAllowFiles(true);
            asn.setMaxScore(new BigDecimal("100.00"));
            return assignments.save(asn);
        });
        var sub = submissionService.submitText(a.getId(), student.getId(), "Initial text");

        // 1. Disallowed extension rejected upfront at presign stage
        assertEquals(ErrorCode.VALIDATION_FAILED, assertThrows(BusinessException.class, () ->
                submissionService.requestFileUploadUrl(sub.id(), student.getId(),
                        new RequestFileUploadRequest("scan.png", "image/png", 1024L))).getCode());
        assertEquals(ErrorCode.VALIDATION_FAILED, assertThrows(BusinessException.class, () ->
                submissionService.requestFileUploadUrl(sub.id(), student.getId(),
                        new RequestFileUploadRequest("notes.txt", "text/plain", 512L))).getCode());

        // 2. Spoofed PDF (wrong magic bytes) -> deleted from S3 & 400 VALIDATION_FAILED
        var fakePdfReq = submissionService.requestFileUploadUrl(sub.id(), student.getId(),
                new RequestFileUploadRequest("fake.pdf", "application/pdf", 200L));
        mockS3File("not a real pdf".getBytes(StandardCharsets.UTF_8));
        assertEquals(ErrorCode.VALIDATION_FAILED, assertThrows(BusinessException.class, () ->
                submissionService.completeFileUpload(fakePdfReq.fileId(), student.getId(),
                        new CompleteFileUploadRequest(200L))).getCode());
        verify(s3Client, atLeastOnce()).deleteObject(any(DeleteObjectRequest.class));

        // 3. Too-short PDF (< 50 words / < 300 chars, like a scanned image PDF) -> deleted & rejected
        byte[] shortPdf = buildPdfBytes(List.of("Too short essay."));
        var shortPdfReq = submissionService.requestFileUploadUrl(sub.id(), student.getId(),
                new RequestFileUploadRequest("short.pdf", "application/pdf", (long) shortPdf.length));
        mockS3File(shortPdf);
        assertEquals(ErrorCode.VALIDATION_FAILED, assertThrows(BusinessException.class, () ->
                submissionService.completeFileUpload(shortPdfReq.fileId(), student.getId(),
                        new CompleteFileUploadRequest((long) shortPdf.length))).getCode());

        // 4. Encrypted PDF -> rejected cleanly
        byte[] encryptedPdf = buildEncryptedPdfBytes();
        var encReq = submissionService.requestFileUploadUrl(sub.id(), student.getId(),
                new RequestFileUploadRequest("locked.pdf", "application/pdf", (long) encryptedPdf.length));
        mockS3File(encryptedPdf);
        assertEquals(ErrorCode.VALIDATION_FAILED, assertThrows(BusinessException.class, () ->
                submissionService.completeFileUpload(encReq.fileId(), student.getId(),
                        new CompleteFileUploadRequest((long) encryptedPdf.length))).getCode());

        // 5. ZIP without word/document.xml -> rejected
        byte[] badZip = buildZipBytes("other/file.txt", "hello world");
        var badDocxReq = submissionService.requestFileUploadUrl(sub.id(), student.getId(),
                new RequestFileUploadRequest("bad.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", (long) badZip.length));
        mockS3File(badZip);
        assertEquals(ErrorCode.VALIDATION_FAILED, assertThrows(BusinessException.class, () ->
                submissionService.completeFileUpload(badDocxReq.fileId(), student.getId(),
                        new CompleteFileUploadRequest((long) badZip.length))).getCode());

        // 6. XXE-hardened DOCX: DTD/entity declaration rejected
        String xxeXml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE foo [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                  <w:body><w:p><w:r><w:t>&xxe;</w:t></w:r></w:p></w:body>
                </w:document>
                """;
        byte[] xxeDocx = buildZipBytes("word/document.xml", xxeXml);
        assertEquals(ErrorCode.VALIDATION_FAILED, assertThrows(BusinessException.class, () ->
                essayDocumentValidator.validate("xxe.docx", xxeDocx)).getCode());

        // 7. Valid Vietnamese Unicode DOCX (>= 50 words, >= 300 chars) succeeds & persists counts
        String vietnameseParagraph = "Bài luận phân tích sâu sắc về tác động của trí tuệ nhân tạo trong giáo dục đại học Việt Nam, "
                + "nêu bật các cơ hội đổi mới phương pháp giảng dạy, nâng cao năng lực tự học của sinh viên, "
                + "cùng những thách thức về liêm chính học thuật và bảo mật dữ liệu cá nhân hiện nay. "
                + "Qua đó đề xuất nhiều giải pháp quản trị học tập hiệu quả, minh bạch và phát triển bền vững cho nhà trường trong kỷ nguyên số.";
        String docXml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
                + "<w:body><w:p><w:r><w:t>" + vietnameseParagraph + "</w:t></w:r></w:p></w:body></w:document>";
        byte[] validDocx = buildZipBytes("word/document.xml", docXml);
        var validDocxReq = submissionService.requestFileUploadUrl(sub.id(), student.getId(),
                new RequestFileUploadRequest("essay-vn.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", (long) validDocx.length));
        mockS3File(validDocx);
        var completed = submissionService.completeFileUpload(validDocxReq.fileId(), student.getId(),
                new CompleteFileUploadRequest((long) validDocx.length));
        assertEquals(UploadStatus.AVAILABLE, completed.uploadStatus());
        assertNotNull(completed.extractedWordCount());
        assertNotNull(completed.extractedCharCount());
        assertTrue(completed.extractedWordCount() >= 50);
        assertTrue(completed.extractedCharCount() >= 300);
    }

    @Test
    void atomicClaimHeartbeatReleaseExpirySchedulerResubmitBlockAndRubricPersistence() {
        record Fixture(Assignment assignment, AssignmentRubricCriterion c1, AssignmentRubricCriterion c2) {}
        Fixture f = new TransactionTemplate(txManager).execute(s -> {
            Assignment asn = new Assignment();
            asn.setCourse(courseA1);
            asn.setCreatedBy(rootAdmin);
            asn.setTitle("Claim & Rubric Essay");
            asn.setMaxSubmissions(3);
            asn.setAllowText(true);
            asn.setAllowFiles(true);
            asn.setMaxScore(new BigDecimal("100.00"));
            asn = assignments.save(asn);

            AssignmentRubricCriterion c1 = new AssignmentRubricCriterion();
            c1.setAssignment(asn);
            c1.setTitle("Lap luan");
            c1.setMaxPoints(new BigDecimal("60.00"));
            c1.setPosition(0);
            em.persist(c1);

            AssignmentRubricCriterion c2 = new AssignmentRubricCriterion();
            c2.setAssignment(asn);
            c2.setTitle("Trinh bay");
            c2.setMaxPoints(new BigDecimal("40.00"));
            c2.setPosition(1);
            em.persist(c2);

            return new Fixture(asn, c1, c2);
        });

        var sub = submissionService.submitText(f.assignment().getId(), student.getId(), "Essay lan 1");
        UUID subId = sub.id();

        // GV1 claims submission -> version increments 0 -> 1, lease is ~30m
        ClaimSubmissionResponse claim = gradingService.claim(subId, gv1.getId(), "INSTRUCTOR");
        assertEquals(gv1.getId(), claim.claimedBy());
        assertEquals(1L, claim.version());
        assertTrue(claim.claimExpiresAt().isAfter(Instant.now().plus(28, ChronoUnit.MINUTES)));

        // Co-teacher cannot claim while active
        assertEquals(ErrorCode.SUBMISSION_CLAIMED, assertThrows(BusinessException.class, () ->
                gradingService.claim(subId, gvCoTeacher.getId(), "INSTRUCTOR")).getCode());

        // Heartbeat with valid lockToken extends expiry without bumping version
        Instant beforeHeartbeatExp = claim.claimExpiresAt();
        ClaimSubmissionResponse hb = gradingService.heartbeat(
                subId, gv1.getId(), "INSTRUCTOR", new LockTokenRequest(claim.lockToken()));
        assertEquals(1L, hb.version());
        assertFalse(hb.claimExpiresAt().isBefore(beforeHeartbeatExp));

        // Heartbeat with wrong token or wrong teacher fails 409 CLAIM_LOCK_MISMATCH
        assertEquals(ErrorCode.CLAIM_LOCK_MISMATCH, assertThrows(BusinessException.class, () ->
                gradingService.heartbeat(subId, gv1.getId(), "INSTRUCTOR", new LockTokenRequest(UUID.randomUUID()))).getCode());
        assertEquals(ErrorCode.CLAIM_LOCK_MISMATCH, assertThrows(BusinessException.class, () ->
                gradingService.heartbeat(subId, gvCoTeacher.getId(), "INSTRUCTOR", new LockTokenRequest(claim.lockToken()))).getCode());

        // Student cannot resubmit or upload while claimed, and canSubmit is false
        var studentAssignments = submissionService.listForCourse(courseA1.getId(), student.getId());
        assertFalse(studentAssignments.stream().filter(x -> x.id().equals(f.assignment().getId())).findFirst().orElseThrow().canSubmit());
        assertEquals(ErrorCode.SUBMISSION_CLAIMED, assertThrows(BusinessException.class, () ->
                submissionService.submitText(f.assignment().getId(), student.getId(), "Resubmit blocked")).getCode());
        assertEquals(ErrorCode.SUBMISSION_CLAIMED, assertThrows(BusinessException.class, () ->
                submissionService.requestFileUploadUrl(subId, student.getId(),
                        new RequestFileUploadRequest("b.pdf", "application/pdf", 1024L))).getCode());

        // Pending grading queue includes CLAIMED with claim metadata
        var pending = gradebookService.pendingGrading(gv1.getId(), "INSTRUCTOR");
        var pendingRow = pending.stream().filter(p -> p.submissionId().equals(subId)).findFirst().orElseThrow();
        assertEquals("CLAIMED", pendingRow.status());
        assertEquals(gv1.getId(), pendingRow.claimedBy());

        // Co-teacher cannot release active claim; GV1 can release and restores SUBMITTED
        assertEquals(ErrorCode.CLAIM_LOCK_MISMATCH, assertThrows(BusinessException.class, () ->
                gradingService.release(subId, gvCoTeacher.getId(), "INSTRUCTOR", new LockTokenRequest(claim.lockToken()))).getCode());
        var released = gradingService.release(subId, gv1.getId(), "INSTRUCTOR", new LockTokenRequest(claim.lockToken()));
        assertEquals(AssignmentStatus.SUBMITTED, released.status());
        assertNull(released.claimedBy());

        // Claim again, backdate claim_expires_at, and verify ClaimExpiryScheduler.sweep() releases it
        ClaimSubmissionResponse claim2 = gradingService.claim(subId, gv1.getId(), "INSTRUCTOR");
        jdbc.update("update assignment_submissions set claim_expires_at = ? where id = ?",
                java.sql.Timestamp.from(Instant.now().minus(5, ChronoUnit.MINUTES)), subId);
        claimExpiryScheduler.sweep();
        AssignmentSubmission afterSweep = submissions.findById(subId).orElseThrow();
        assertEquals(AssignmentStatus.SUBMITTED, afterSweep.getStatus());
        assertNull(afterSweep.getClaimedBy());
        assertNull(afterSweep.getLockToken());

        // Co-teacher claims after sweep & grades with rubric snapshot (invalid bounds rejected first)
        ClaimSubmissionResponse claim3 = gradingService.claim(subId, gvCoTeacher.getId(), "INSTRUCTOR");
        assertEquals(ErrorCode.VALIDATION_FAILED, assertThrows(BusinessException.class, () ->
                gradingService.grade(subId, gvCoTeacher.getId(), "INSTRUCTOR",
                        new GradeSubmissionRequest(
                                new BigDecimal("80.00"),
                                "Over",
                                claim3.version(),
                                claim3.lockToken(),
                                List.of(new GradeRubricScoreItem(f.c1().getId(), "Lap luan", new BigDecimal("60.00"), new BigDecimal("70.00"), "Too high", 0))))).getCode());

        // Wrong lockToken fails with 409 CLAIM_LOCK_MISMATCH
        assertEquals(ErrorCode.CLAIM_LOCK_MISMATCH, assertThrows(BusinessException.class, () ->
                gradingService.grade(subId, gvCoTeacher.getId(), "INSTRUCTOR",
                        new GradeSubmissionRequest(new BigDecimal("80.00"), "Wrong lock", claim3.version(), UUID.randomUUID(), List.of()))).getCode());

        var graded1 = gradingService.grade(subId, gvCoTeacher.getId(), "INSTRUCTOR",
                new GradeSubmissionRequest(
                        new BigDecimal("80.00"),
                        "Tot",
                        claim3.version(),
                        claim3.lockToken(),
                        List.of(
                                new GradeRubricScoreItem(f.c1().getId(), "Lap luan", new BigDecimal("60.00"), new BigDecimal("50.00"), "Sau sac", 0),
                                new GradeRubricScoreItem(f.c2().getId(), "Trinh bay", new BigDecimal("40.00"), new BigDecimal("30.00"), "Ro rang", 1))));
        assertEquals(AssignmentStatus.GRADED, graded1.status());
        assertNull(graded1.claimedBy());
        assertEquals(2, graded1.rubricScores().size());

        // Student sees rubricScores on getMySubmission
        var mySub = submissionService.getMySubmission(f.assignment().getId(), student.getId()).orElseThrow();
        assertEquals(2, mySub.rubricScores().size());
        assertEquals(0, new BigDecimal("50.00").compareTo(mySub.rubricScores().getFirst().awardedPoints()));

        // Student resubmits -> PENDING_REGRADE -> GV1 claims -> gradebook still treats CLAIMED regrade as pending -> regrade replaces rubric rows cleanly
        submissionService.submitText(f.assignment().getId(), student.getId(), "Essay lan 2");
        ClaimSubmissionResponse regradeClaim = gradingService.claim(subId, gv1.getId(), "INSTRUCTOR");
        var gbDuringClaim = gradebookService.gradebook(courseA1.getId(), gv1.getId(), "INSTRUCTOR");
        assertTrue(gbDuringClaim.rows().getFirst().pending());

        var graded2 = gradingService.grade(subId, gv1.getId(), "INSTRUCTOR",
                new GradeSubmissionRequest(
                        new BigDecimal("92.00"),
                        "Cai thien ro ret",
                        regradeClaim.version(),
                        regradeClaim.lockToken(),
                        List.of(
                                new GradeRubricScoreItem(f.c1().getId(), "Lap luan", new BigDecimal("60.00"), new BigDecimal("56.00"), "Xuat sac", 0),
                                new GradeRubricScoreItem(f.c2().getId(), "Trinh bay", new BigDecimal("40.00"), new BigDecimal("36.00"), "Chinh chu", 1))));
        assertEquals(0, new BigDecimal("92.00").compareTo(graded2.score()));
        assertEquals(2, graded2.rubricScores().size());

        AssignmentGrade gradeEntity = assignmentGrades.findBySubmission_Id(subId).orElseThrow();
        assertEquals(2, gradeRubricScores.findByGrade_IdOrderByPositionAsc(gradeEntity.getId()).size());
    }

    @Test
    void gap06CrossCourseSubjectAppealsAccessExactDeltaAndResubmitBlock() throws Exception {
        Assignment a = new TransactionTemplate(txManager).execute(s -> {
            Assignment asn = new Assignment();
            asn.setCourse(courseA1);
            asn.setCreatedBy(rootAdmin);
            asn.setTitle("Appeal Essay");
            asn.setMaxSubmissions(3);
            asn.setAllowText(true);
            asn.setAllowFiles(true);
            asn.setMaxScore(new BigDecimal("100.00"));
            Assignment saved = assignments.save(asn);

            AssignmentRubricCriterion cr = new AssignmentRubricCriterion();
            cr.setAssignment(saved);
            cr.setTitle("Noi dung");
            cr.setMaxPoints(new BigDecimal("100.00"));
            cr.setPosition(0);
            em.persist(cr);
            return saved;
        });

        var sub = submissionService.submitText(a.getId(), student.getId(), "Essay phuc khao");
        byte[] pdfBytes = buildPdfBytes(List.of(
                "Paragraph 1 contains clear analytical reasoning and structured academic essay content for appeal review.",
                "Paragraph 2 contains clear analytical reasoning and structured academic essay content for appeal review.",
                "Paragraph 3 contains clear analytical reasoning and structured academic essay content for appeal review.",
                "Paragraph 4 contains clear analytical reasoning and structured academic essay content for appeal review.",
                "Paragraph 5 contains clear analytical reasoning and structured academic essay content for appeal review."));
        var uploadUrl = submissionService.requestFileUploadUrl(sub.id(), student.getId(),
                new RequestFileUploadRequest("appeal.pdf", "application/pdf", (long) pdfBytes.length));
        mockS3File(pdfBytes);
        submissionService.completeFileUpload(uploadUrl.fileId(), student.getId(), new CompleteFileUploadRequest((long) pdfBytes.length));

        // Grade initially at 50/100 by gv1
        var graded = gradingService.grade(sub.id(), gv1.getId(), "INSTRUCTOR",
                new GradeSubmissionRequest(new BigDecimal("50.00"), "Initial", 0L));
        assertEquals(AssignmentStatus.GRADED, graded.status());

        // Before appeal: gv2 (courseA2, same subjectA) cannot read courseA1 file or rubric
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(BusinessException.class, () ->
                submissionService.getFileViewUrl(uploadUrl.fileId(), gv2.getId(), "INSTRUCTOR")).getCode());
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(BusinessException.class, () ->
                rubricReadController.getRubric(jwtFor(gv2), a.getId())).getCode());

        // Student files appeal -> gv2 & gvCoTeacher notified, gv1 (firstGrader) NOT notified
        var appeal = appealService.create(student.getId(),
                new AppealDtos.CreateRequest("ASSIGNMENT_SUBMISSION", sub.id(), "Xem xet lai"));
        verify(notificationPublisher).send(eq(gv2.getId()), eq("APPEAL_CREATED"), anyString(), anyString(), anyString(), eq(courseA1.getId()));
        verify(notificationPublisher).send(eq(gvCoTeacher.getId()), eq("APPEAL_CREATED"), anyString(), anyString(), anyString(), eq(courseA1.getId()));
        verify(notificationPublisher, never()).send(eq(gv1.getId()), eq("APPEAL_CREATED"), anyString(), anyString(), anyString(), any());

        // Resubmit is blocked once an appeal exists, and canSubmit is false
        assertFalse(submissionService.listForCourse(courseA1.getId(), student.getId()).getFirst().canSubmit());
        assertEquals(ErrorCode.INVALID_STATE_TRANSITION, assertThrows(BusinessException.class, () ->
                submissionService.submitText(a.getId(), student.getId(), "Sneaky resubmit")).getCode());

        // AppealService.forStaff: gv2 sees appeal across courses in subjectA with canResolve=true; gv1 sees canResolve=false; otherSubjectGv sees nothing
        var gv2Appeals = appealService.forStaff(gv2.getId(), "INSTRUCTOR");
        assertTrue(gv2Appeals.stream().anyMatch(x -> x.id().equals(appeal.id()) && x.canResolve()));
        var gv1Appeals = appealService.forStaff(gv1.getId(), "INSTRUCTOR");
        assertTrue(gv1Appeals.stream().anyMatch(x -> x.id().equals(appeal.id()) && !x.canResolve()));
        assertTrue(appealService.forStaff(otherSubjectGv.getId(), "INSTRUCTOR").isEmpty());

        // Root admin sees canResolve=false while other subject instructors exist
        assertTrue(appealService.forStaff(rootAdmin.getId(), "ADMIN").stream()
                .anyMatch(x -> x.id().equals(appeal.id()) && !x.canResolve()));

        // While OPEN appeal exists: gv2 CAN access fileViewUrl & rubric; otherSubjectGv still FORBIDDEN
        assertNotNull(submissionService.getFileViewUrl(uploadUrl.fileId(), gv2.getId(), "INSTRUCTOR"));
        assertEquals(1, rubricReadController.getRubric(jwtFor(gv2), a.getId()).size());
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(BusinessException.class, () ->
                submissionService.getFileViewUrl(uploadUrl.fileId(), otherSubjectGv.getId(), "INSTRUCTOR")).getCode());
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(BusinessException.class, () ->
                rubricReadController.getRubric(jwtFor(otherSubjectGv), a.getId())).getCode());

        // Exact 15.00% delta (50 -> 65 / 100) must NOT trigger highDeltaAlert
        var resolvedExact15 = appealService.resolve(appeal.id(), gv2.getId(), "INSTRUCTOR",
                new AppealDtos.ResolveRequest(true, "Dung 15%", new BigDecimal("65.00")));
        assertEquals(0, new BigDecimal("15.00").compareTo(resolvedExact15.deltaPercent()));
        assertFalse(resolvedExact15.highDeltaAlert());
        verify(notificationPublisher, never()).send(any(), eq("APPEAL_HIGH_DELTA"), anyString(), anyString(), anyString(), any());

        // Once appeal is resolved (no longer OPEN), gv2 loses cross-course file/rubric access
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(BusinessException.class, () ->
                submissionService.getFileViewUrl(uploadUrl.fileId(), gv2.getId(), "INSTRUCTOR")).getCode());
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(BusinessException.class, () ->
                rubricReadController.getRubric(jwtFor(gv2), a.getId())).getCode());

        // Create second assignment to test >15% delta (50 -> 66 / 100 = 16.00%) + persisted delta in forStaff/mine
        Assignment a2 = new TransactionTemplate(txManager).execute(s -> {
            Assignment asn = new Assignment();
            asn.setCourse(courseA1);
            asn.setCreatedBy(rootAdmin);
            asn.setTitle("High Delta Essay");
            asn.setMaxScore(new BigDecimal("100.00"));
            return assignments.save(asn);
        });
        var sub2 = submissionService.submitText(a2.getId(), student.getId(), "Essay 2");
        gradingService.grade(sub2.id(), gv1.getId(), "INSTRUCTOR",
                new GradeSubmissionRequest(new BigDecimal("50.00"), "Init", 0L));
        var appeal2 = appealService.create(student.getId(),
                new AppealDtos.CreateRequest("ASSIGNMENT_SUBMISSION", sub2.id(), "Cham lai 2"));
        var resolved16 = appealService.resolve(appeal2.id(), gv2.getId(), "INSTRUCTOR",
                new AppealDtos.ResolveRequest(true, "Tang 16%", new BigDecimal("66.00")));
        assertEquals(0, new BigDecimal("16.00").compareTo(resolved16.deltaPercent()));
        assertTrue(resolved16.highDeltaAlert());
        verify(notificationPublisher, atLeastOnce()).send(
                eq(rootAdmin.getId()), eq("APPEAL_HIGH_DELTA"), anyString(), anyString(), anyString(), eq(courseA1.getId()));

        var listedAfter = appealService.forStaff(gv2.getId(), "INSTRUCTOR").stream()
                .filter(x -> x.id().equals(appeal2.id())).findFirst().orElseThrow();
        assertEquals(0, new BigDecimal("16.00").compareTo(listedAfter.deltaPercent()));
        assertTrue(listedAfter.highDeltaAlert());
        assertFalse(listedAfter.canResolve());
    }

    @Test
    void soleInstructorAppealNotifiesOnlyRootAdminAndSetsCanResolveAccordingly() {
        Assignment soleAsn = new TransactionTemplate(txManager).execute(s -> {
            enrollStudent(courseB1, student, rootAdmin);
            Assignment asn = new Assignment();
            asn.setCourse(courseB1);
            asn.setCreatedBy(rootAdmin);
            asn.setTitle("Sole GV Essay");
            asn.setMaxScore(BigDecimal.TEN);
            return assignments.save(asn);
        });
        var sub = submissionService.submitText(soleAsn.getId(), student.getId(), "Bai lam mon Su");
        gradingService.grade(sub.id(), otherSubjectGv.getId(), "INSTRUCTOR",
                new GradeSubmissionRequest(BigDecimal.valueOf(5), "Initial", 0L));

        var appeal = appealService.create(student.getId(),
                new AppealDtos.CreateRequest("ASSIGNMENT_SUBMISSION", sub.id(), "Phuc khao fallback"));
        verify(notificationPublisher).send(eq(rootAdmin.getId()), eq("APPEAL_CREATED"), anyString(), anyString(), anyString(), eq(courseB1.getId()));
        verify(notificationPublisher, never()).send(eq(ordinaryAdmin.getId()), eq("APPEAL_CREATED"), anyString(), anyString(), anyString(), any());
        verify(notificationPublisher, never()).send(eq(otherSubjectGv.getId()), eq("APPEAL_CREATED"), anyString(), anyString(), anyString(), any());

        assertTrue(appealService.forStaff(rootAdmin.getId(), "ADMIN").stream()
                .anyMatch(x -> x.id().equals(appeal.id()) && x.canResolve()));
        assertTrue(appealService.forStaff(ordinaryAdmin.getId(), "ADMIN").stream()
                .anyMatch(x -> x.id().equals(appeal.id()) && !x.canResolve()));
    }

    private void mockS3File(byte[] bytes) {
        when(s3Client.headObject(any(HeadObjectRequest.class)))
                .thenReturn(HeadObjectResponse.builder().contentLength((long) bytes.length).contentType("application/octet-stream").build());
        when(s3Client.getObject(any(GetObjectRequest.class)))
                .thenAnswer(inv -> new ResponseInputStream<>(
                        GetObjectResponse.builder().contentLength((long) bytes.length).build(),
                        new ByteArrayInputStream(bytes)));
    }

    private User mkUser(String email, UserRole role, boolean root, String name) {
        User u = new User();
        u.setEmail(email);
        u.setRole(role);
        u.setRootAdmin(root);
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
        ic.setCode("W3-" + UUID.randomUUID().toString().substring(0, 6));
        ic.setCreatedBy(creator);
        em.persist(ic);
        Enrollment e = new Enrollment();
        e.setCourse(c);
        e.setStudent(st);
        e.setInviteCode(ic);
        e.setStatus(EnrollmentStatus.ACTIVE);
        enrollments.save(e);
    }

    private static Jwt jwtFor(User u) {
        return Jwt.withTokenValue("tok")
                .header("alg", "none")
                .subject(u.getId().toString())
                .claim("role", u.getRole().name())
                .build();
    }

    private static byte[] buildPdfBytes(List<String> lines) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 11);
                cs.newLineAtOffset(50, 720);
                for (String line : lines) {
                    cs.showText(line);
                    cs.newLineAtOffset(0, -16);
                }
                cs.endText();
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] buildEncryptedPdfBytes() throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            AccessPermission ap = new AccessPermission();
            StandardProtectionPolicy spp = new StandardProtectionPolicy("owner", "user", ap);
            spp.setEncryptionKeyLength(128);
            doc.protect(spp);
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] buildZipBytes(String entryName, String content) throws Exception {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream(); ZipOutputStream zos = new ZipOutputStream(out)) {
            zos.putNextEntry(new ZipEntry(entryName));
            zos.write(content.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.finish();
            return out.toByteArray();
        }
    }
}
