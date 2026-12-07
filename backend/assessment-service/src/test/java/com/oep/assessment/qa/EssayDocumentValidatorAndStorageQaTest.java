package com.oep.assessment.qa;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.oep.assessment.repository.AssignmentRepository;
import com.oep.assessment.repository.AssignmentSubmissionRepository;
import com.oep.assessment.repository.CompletionWaiverRepository;
import com.oep.assessment.repository.EnrollmentRepository;
import com.oep.assessment.repository.QuizAttemptRepository;
import com.oep.assessment.repository.QuizRepository;
import com.oep.assessment.scheduler.AssignmentDeadlineReminderScheduler;
import com.oep.assessment.scheduler.ClaimExpiryScheduler;
import com.oep.assessment.scheduler.QuizDeadlineReminderScheduler;
import com.oep.assessment.service.ActiveExamLockPublisher;
import com.oep.assessment.service.ActiveExamLockService;
import com.oep.assessment.service.AuditTrail;
import com.oep.assessment.service.EssayDocumentValidator;
import com.oep.assessment.service.NotificationPublisher;
import com.oep.assessment.service.StorageService;
import com.oep.coremodel.entity.assignment.Assignment;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.enrollment.CompletionWaiver;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.entity.system.AuditLog;
import com.oep.coremodel.entity.system.OutboxEvent;
import com.oep.coremodel.enums.CourseLifecycleStatus;
import com.oep.coremodel.enums.EnrollmentStatus;
import com.oep.coremodel.enums.QuizAttemptStatus;
import com.oep.coremodel.enums.QuizType;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import jakarta.persistence.EntityManager;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class EssayDocumentValidatorAndStorageQaTest {

    private final EssayDocumentValidator validator = new EssayDocumentValidator();

    private static byte[] buildPdfBytes(String paragraph, String password) throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(font, 10);
                cs.newLineAtOffset(40, 720);
                String[] words = paragraph.split("\\s+");
                StringBuilder line = new StringBuilder();
                for (String w : words) {
                    if (line.length() + w.length() > 75) {
                        cs.showText(line.toString());
                        cs.newLineAtOffset(0, -14);
                        line.setLength(0);
                    }
                    if (!line.isEmpty()) line.append(' ');
                    line.append(w);
                }
                if (!line.isEmpty()) {
                    cs.showText(line.toString());
                }
                cs.endText();
            }
            if (password != null) {
                StandardProtectionPolicy policy = new StandardProtectionPolicy(password, password, new AccessPermission());
                policy.setEncryptionKeyLength(128);
                doc.protect(policy);
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] buildDocxBytes(String xmlBody, boolean includeDocumentXml) throws IOException {
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream();
             ZipOutputStream zos = new ZipOutputStream(baos)) {
            zos.putNextEntry(new ZipEntry("word/"));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zos.write("<Types/>".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            if (includeDocumentXml) {
                zos.putNextEntry(new ZipEntry("word/document.xml"));
                zos.write(xmlBody.getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
            zos.finish();
            return baos.toByteArray();
        }
    }

    private static String sixtyWordEssay() {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= 65; i++) {
            sb.append("academicWord").append(i).append(' ');
        }
        return sb.toString();
    }

    @Test
    void essayValidatorAcceptsValidPdfAndRejectsShortEncryptedOrCorruptPdfs() throws IOException {
        byte[] validPdf = buildPdfBytes(sixtyWordEssay(), null);
        EssayDocumentValidator.ValidationResult res = validator.validate("  Essay_Submission.PDF ", validPdf);
        assertThat(res.wordCount()).isGreaterThanOrEqualTo(50);
        assertThat(res.charCount()).isGreaterThanOrEqualTo(300);

        byte[] shortPdf = buildPdfBytes("Too short essay with only eight tiny words.", null);
        assertThatThrownBy(() -> validator.validate("short.pdf", shortPdf))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));

        byte[] encryptedPdf = buildPdfBytes(sixtyWordEssay(), "secret123");
        assertThatThrownBy(() -> validator.validate("locked.pdf", encryptedPdf))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("mật khẩu");

        assertThatThrownBy(() -> validator.validate("fake.pdf", "NOT_A_PDF".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("%PDF-");

        assertThatThrownBy(() -> validator.validate("corrupt.pdf", "%PDF-1.7 broken bytes".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void essayValidatorAcceptsValidDocxAndRejectsInvalidExtensionsAndCorruptDocx() throws IOException {
        String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
                + "<w:body><w:p><w:r><w:t>" + sixtyWordEssay() + "</w:t><w:tab/><w:br/><w:t>conclusionParagraph</w:t></w:r></w:p></w:body>"
                + "</w:document>";
        byte[] validDocx = buildDocxBytes(xml, true);
        EssayDocumentValidator.ValidationResult res = validator.validate("report.docx", validDocx);
        assertThat(res.wordCount()).isGreaterThanOrEqualTo(66);
        assertThat(res.charCount()).isGreaterThanOrEqualTo(300);

        byte[] missingDocXml = buildDocxBytes("", false);
        assertThatThrownBy(() -> validator.validate("missing.docx", missingDocXml))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("word/document.xml");

        byte[] badXmlDocx = buildDocxBytes("<w:document><unclosed>", true);
        assertThatThrownBy(() -> validator.validate("badxml.docx", badXmlDocx))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("XML");

        assertThatThrownBy(() -> validator.validate("notzip.docx", "PLAIN_TEXT".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("ZIP");

        assertThatThrownBy(() -> validator.validate("essay.txt", new byte[]{1, 2, 3}))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> validator.validate(null, new byte[]{1}))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> validator.validate("empty.pdf", new byte[0]))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void storageServiceHandlesKeysPresignInspectReadCapAndDelete() throws Exception {
        S3Presigner presigner = mock(S3Presigner.class);
        S3Client s3 = mock(S3Client.class);
        StorageService storage = new StorageService(presigner, s3);
        ReflectionTestUtils.setField(storage, "bucket", "oep-test-bucket");
        ReflectionTestUtils.setField(storage, "uploadUrlTtlSeconds", 900L);
        ReflectionTestUtils.setField(storage, "viewUrlTtlSeconds", 600L);

        assertThat(storage.newObjectKey("my essay (final).pdf")).startsWith("submissions/").endsWith("my_essay__final_.pdf");
        assertThat(storage.newObjectKey("   ")).endsWith("/file");
        assertThat(storage.newObjectKey(null)).endsWith("/file");

        PresignedPutObjectRequest putPresigned = mock(PresignedPutObjectRequest.class);
        when(putPresigned.url()).thenReturn(URI.create("https://s3.local/put").toURL());
        when(presigner.presignPutObject(any(PutObjectPresignRequest.class))).thenReturn(putPresigned);

        assertThat(storage.presignUpload("submissions/1/essay.pdf", "application/pdf")).isEqualTo("https://s3.local/put");
        assertThatThrownBy(() -> storage.presignUpload("submissions/1/xss.pdf", "text/html; charset=utf-8"))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> storage.presignUpload("submissions/1/malware.exe", "application/octet-stream"))
                .isInstanceOf(BusinessException.class);

        PresignedGetObjectRequest getPresigned = mock(PresignedGetObjectRequest.class);
        when(getPresigned.url()).thenReturn(URI.create("https://s3.local/get").toURL());
        when(presigner.presignGetObject(any(GetObjectPresignRequest.class))).thenReturn(getPresigned);
        assertThat(storage.presignView("submissions/1/essay.pdf")).isEqualTo("https://s3.local/get");

        when(s3.headObject(any(HeadObjectRequest.class))).thenReturn(
                HeadObjectResponse.builder().contentLength(4096L).contentType("application/pdf").build());
        StorageService.StoredObjectInfo info = storage.inspectObject("submissions/1/essay.pdf");
        assertThat(info.sizeBytes()).isEqualTo(4096L);
        assertThat(info.mimeType()).isEqualTo("application/pdf");

        byte[] sample = "hello-s3-bytes".getBytes(StandardCharsets.UTF_8);
        when(s3.getObject(any(GetObjectRequest.class))).thenAnswer(inv -> new ResponseInputStream<>(
                GetObjectResponse.builder().build(),
                AbortableInputStream.create(new ByteArrayInputStream(sample))));
        assertThat(storage.getObjectBytes("submissions/1/essay.pdf", 100)).isEqualTo(sample);

        assertThatThrownBy(() -> storage.getObjectBytes("submissions/1/essay.pdf", 5))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> storage.getObjectBytes("submissions/1/essay.pdf", 0))
                .isInstanceOf(IllegalArgumentException.class);

        when(s3.getObject(any(GetObjectRequest.class))).thenThrow(new RuntimeException("S3 read error"));
        assertThatThrownBy(() -> storage.getObjectBytes("submissions/1/essay.pdf", 100))
                .isInstanceOf(BusinessException.class);

        doThrow(new RuntimeException("ignore")).when(s3).deleteObject(any(DeleteObjectRequest.class));
        storage.deleteObject("submissions/1/essay.pdf"); // swallowed cleanly
    }

    @Test
    @SuppressWarnings("unchecked")
    void activeExamLockServicePublisherAuditTrailNotificationAndSchedulers() throws Exception {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valOps);
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        EntityManager em = mock(EntityManager.class);
        AuditTrail audit = new AuditTrail(mapper);
        ReflectionTestUtils.setField(audit, "em", em);

        UUID actorId = UUID.randomUUID();
        User actorRef = new User();
        actorRef.setId(actorId);
        when(em.getReference(User.class, actorId)).thenReturn(actorRef);
        audit.record(actorId, "TEST_ACT", "QUIZ", UUID.randomUUID(), Map.of("k", "v"));
        audit.record(actorId, "TEST_EMPTY", "QUIZ", UUID.randomUUID(), Map.of());

        ObjectMapper brokenMapper = mock(ObjectMapper.class);
        when(brokenMapper.writeValueAsString(any())).thenThrow(new JsonProcessingException("err") {});
        AuditTrail brokenAudit = new AuditTrail(brokenMapper);
        ReflectionTestUtils.setField(brokenAudit, "em", em);
        brokenAudit.record(actorId, "TEST_BROKEN", "QUIZ", UUID.randomUUID(), Map.of("k", "v"));
        verify(em, times(3)).persist(any(AuditLog.class));

        NotificationPublisher notifPub = new NotificationPublisher(mapper);
        ReflectionTestUtils.setField(notifPub, "em", em);
        notifPub.send(actorId, "QUIZ_GRADED", "Title", "Msg", "dedupe-1", UUID.randomUUID());
        verify(em).persist(any(OutboxEvent.class));

        // ActiveExamLockService: device lock check, handover, Redis fallback to DB, DB failure -> EXAM_LOCK_UNAVAILABLE
        QuizAttemptRepository attemptRepo = mock(QuizAttemptRepository.class);
        ActiveExamLockService lockService = new ActiveExamLockService(redis, mapper, audit, attemptRepo);

        UUID studentId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();
        Course course = new Course();
        course.setId(UUID.randomUUID());
        Quiz quiz = new Quiz();
        quiz.setId(UUID.randomUUID());
        quiz.setCourse(course);
        quiz.setQuizType(QuizType.POST_TEST);
        quiz.setTimeLimitSeconds(600);
        QuizAttempt attempt = new QuizAttempt();
        attempt.setId(attemptId);
        attempt.setQuiz(quiz);
        attempt.setStartedAt(Instant.now());
        Enrollment enr = new Enrollment();
        User st = new User();
        st.setId(studentId);
        enr.setStudent(st);
        attempt.setEnrollment(enr);

        lockService.writeLockAfterCommit(studentId, quiz, attempt, "dev-1");
        ArgumentCaptor<String> jsonCaptor = ArgumentCaptor.forClass(String.class);
        verify(valOps).set(eq("active_exam:" + studentId), jsonCaptor.capture(), any(Duration.class));

        when(valOps.get("active_exam:" + studentId)).thenReturn(jsonCaptor.getValue());
        // Same device passes
        lockService.verifyDeviceAccessBeforeStart(studentId, "dev-1", false, "127.0.0.1", "JUnit");
        // Different device without handover -> EXAM_LOCKED_OTHER_DEVICE
        assertThatThrownBy(() -> lockService.verifyDeviceAccessBeforeStart(studentId, "dev-2", false, "127.0.0.1", "JUnit"))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode()).isEqualTo(ErrorCode.EXAM_LOCKED_OTHER_DEVICE));
        // Different device WITH handover -> records audit and succeeds
        lockService.verifyDeviceAccessBeforeStart(studentId, "dev-2", true, "127.0.0.1", "JUnit");

        // Release matching attemptId
        lockService.releaseAfterCommit(studentId, attemptId);
        verify(redis).delete("active_exam:" + studentId);

        // Redis failure -> fallback to DB active attempt
        when(valOps.get("active_exam:" + studentId)).thenThrow(new RuntimeException("Redis down"));
        when(attemptRepo.findByEnrollment_Student_IdAndStatus(studentId, QuizAttemptStatus.IN_PROGRESS))
                .thenReturn(List.of(attempt));
        assertThatThrownBy(() -> lockService.verifyDeviceAccessBeforeStart(studentId, "dev-2", false, null, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode()).isEqualTo(ErrorCode.EXAM_LOCKED_OTHER_DEVICE));

        // Both Redis and DB fail -> EXAM_LOCK_UNAVAILABLE
        when(attemptRepo.findByEnrollment_Student_IdAndStatus(studentId, QuizAttemptStatus.IN_PROGRESS))
                .thenThrow(new RuntimeException("DB down"));
        assertThatThrownBy(() -> lockService.verifyDeviceAccessBeforeStart(studentId, "dev-2", false, null, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode()).isEqualTo(ErrorCode.EXAM_LOCK_UNAVAILABLE));

        // ActiveExamLockPublisher
        ActiveExamLockPublisher publisher = new ActiveExamLockPublisher(redis);
        publisher.started(attempt);
        publisher.closed(attempt);
        verify(redis).execute(any(), anyList(), any());

        // Schedulers
        AssignmentSubmissionRepository subRepo = mock(AssignmentSubmissionRepository.class);
        when(subRepo.releaseExpiredClaims(any())).thenReturn(2);
        new ClaimExpiryScheduler(subRepo).sweep();
        verify(subRepo).releaseExpiredClaims(any());

        Course pubCourse = new Course();
        pubCourse.setId(UUID.randomUUID());
        pubCourse.setTitle("Java 101");
        pubCourse.setLifecycleStatus(CourseLifecycleStatus.PUBLISHED);
        Enrollment activeEnr = new Enrollment();
        activeEnr.setId(UUID.randomUUID());
        activeEnr.setCourse(pubCourse);
        activeEnr.setStudent(st);
        activeEnr.setStatus(EnrollmentStatus.ACTIVE);

        AssignmentRepository assignRepo = mock(AssignmentRepository.class);
        EnrollmentRepository enrRepo = mock(EnrollmentRepository.class);
        CompletionWaiverRepository waiverRepo = mock(CompletionWaiverRepository.class);
        Assignment dueAssign = new Assignment();
        dueAssign.setId(UUID.randomUUID());
        dueAssign.setCourse(pubCourse);
        dueAssign.setTitle("HW1");
        dueAssign.setDeadline(Instant.now().plusSeconds(3600));
        when(assignRepo.findByDeadlineBetween(any(), any())).thenReturn(List.of(dueAssign));
        when(enrRepo.findByCourse_IdAndStatus(pubCourse.getId(), EnrollmentStatus.ACTIVE)).thenReturn(List.of(activeEnr));
        when(subRepo.findByAssignment_IdAndEnrollment_Id(dueAssign.getId(), activeEnr.getId())).thenReturn(Optional.empty());
        when(waiverRepo.findByEnrollment_IdAndTargetId(activeEnr.getId(), dueAssign.getId())).thenReturn(Optional.empty());
        NotificationPublisher mockNotif = mock(NotificationPublisher.class);
        new AssignmentDeadlineReminderScheduler(assignRepo, enrRepo, subRepo, waiverRepo, mockNotif).remindUpcomingDeadlines();
        verify(mockNotif).send(eq(studentId), eq("ASSIGNMENT_DEADLINE_SOON"), anyString(), anyString(), anyString(), eq(pubCourse.getId()));

        QuizRepository quizRepo = mock(QuizRepository.class);
        quiz.setCourse(pubCourse);
        quiz.setTitle("Q1");
        quiz.setDeadline(Instant.now().plusSeconds(3600));
        when(quizRepo.findByLockedFalseAndDeadlineBetween(any(), any())).thenReturn(List.of(quiz));
        when(attemptRepo.countByQuiz_IdAndEnrollment_Id(quiz.getId(), activeEnr.getId())).thenReturn(0L);
        when(waiverRepo.findByEnrollment_IdAndTargetId(activeEnr.getId(), quiz.getId())).thenReturn(Optional.empty());
        new QuizDeadlineReminderScheduler(quizRepo, enrRepo, attemptRepo, waiverRepo, mockNotif).remindUpcomingDeadlines();
        verify(mockNotif).publish(any());
    }
}
