package com.oep.corelms.qa;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.oep.corelms.dto.PaymentStatus;
import com.oep.corelms.dto.admin.CompleteUploadRequest;
import com.oep.corelms.dto.admin.CreateLessonContentRequest;
import com.oep.corelms.dto.admin.MultipartUploadDtos;
import com.oep.corelms.dto.admin.RequestUploadUrlRequest;
import com.oep.corelms.dto.admin.UpdateLessonContentRequest;
import com.oep.corelms.dto.flag.CreateContentFlagRequest;
import com.oep.corelms.dto.flag.ResolveContentFlagRequest;
import com.oep.corelms.repository.AssignmentRepository;
import com.oep.corelms.repository.AssignmentSubmissionRepository;
import com.oep.corelms.repository.ContentChangeLogRepository;
import com.oep.corelms.repository.ContentIssueFlagRepository;
import com.oep.corelms.repository.CourseChannelRepository;
import com.oep.corelms.repository.CourseInstructorRepository;
import com.oep.corelms.repository.CourseModuleRepository;
import com.oep.corelms.repository.CourseRepository;
import com.oep.corelms.repository.EnrollmentRepository;
import com.oep.corelms.repository.LessonCompletionRuleRepository;
import com.oep.corelms.repository.LessonContentRepository;
import com.oep.corelms.repository.LessonProgressRepository;
import com.oep.corelms.repository.LessonRepository;
import com.oep.corelms.repository.MessageAttachmentRepository;
import com.oep.corelms.repository.MessageRepository;
import com.oep.corelms.repository.QuizAttemptRepository;
import com.oep.corelms.repository.QuizQuestionRepository;
import com.oep.corelms.repository.QuizRepository;
import com.oep.corelms.repository.QuizResultRepository;
import com.oep.corelms.repository.UserProfileRepository;
import com.oep.corelms.repository.UserRepository;
import com.oep.corelms.repository.VideoHeartbeatLogRepository;
import com.oep.corelms.security.AiTutorAssertionIssuer;
import com.oep.corelms.service.AdminLearningOutcomeService;
import com.oep.corelms.service.AdminLessonContentService;
import com.oep.corelms.service.AiTutorIndexOutbox;
import com.oep.corelms.service.AuditLogService;
import com.oep.corelms.service.CdnUrlSigner;
import com.oep.corelms.service.ContentIssueFlagService;
import com.oep.corelms.service.CourseCompletionService;
import com.oep.corelms.service.CourseMessageService;
import com.oep.corelms.service.EnrollmentAccessService;
import com.oep.corelms.service.EventNotifier;
import com.oep.corelms.service.FastTrackEvaluationService;
import com.oep.corelms.service.LessonAccessService;
import com.oep.corelms.service.StorageService;
import com.oep.corelms.service.StreamHeartbeatService;
import com.oep.corelms.service.StudentCourseContentService;
import com.oep.corelms.service.TeacherAccessService;
import com.oep.corelms.service.TranscodeRequester;
import com.oep.corelms.service.TuitionPaymentService;
import com.oep.coremodel.entity.assignment.Assignment;
import com.oep.coremodel.entity.course.ContentIssueFlag;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.course.CourseInstructor;
import com.oep.coremodel.entity.course.CourseModule;
import com.oep.coremodel.entity.course.LearningOutcome;
import com.oep.coremodel.entity.course.Lesson;
import com.oep.coremodel.entity.course.LessonCompletionRule;
import com.oep.coremodel.entity.course.LessonContent;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.enrollment.LessonProgress;
import com.oep.coremodel.entity.enrollment.VideoHeartbeatLog;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.entity.quiz.QuizQuestion;
import com.oep.coremodel.entity.quiz.QuizResult;
import com.oep.coremodel.entity.social.CourseChannel;
import com.oep.coremodel.entity.social.Message;
import com.oep.coremodel.entity.social.MessageAttachment;
import com.oep.coremodel.enums.AccountStatus;
import com.oep.coremodel.enums.BloomLevel;
import com.oep.coremodel.enums.ContentFlagCategory;
import com.oep.coremodel.enums.ContentFlagStatus;
import com.oep.coremodel.enums.ContentFlagTargetType;
import com.oep.coremodel.enums.ContentType;
import com.oep.coremodel.enums.CourseLifecycleStatus;
import com.oep.coremodel.enums.EnrollmentStatus;
import com.oep.coremodel.enums.LessonProgressStatus;
import com.oep.coremodel.enums.QuizAttemptStatus;
import com.oep.coremodel.enums.QuizType;
import com.oep.coremodel.enums.TranscodeStatus;
import com.oep.coremodel.enums.UploadStatus;
import com.oep.coremodel.enums.UserRole;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.AbortMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompleteMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompletedPart;
import software.amazon.awssdk.services.s3.model.CreateMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CreateMultipartUploadResponse;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectsRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Object;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedUploadPartRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.UploadPartPresignRequest;

import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

class LessonContentAndStreamingServiceUnitTest {

    @Test
    @DisplayName("StorageService covers key generation, blocked executable/XSS upload types, presigning, multipart S3 lifecycle, prefix deletion, and CDN view URLs")
    void storageServiceAllOperations() throws Exception {
        S3Presigner presigner = mock(S3Presigner.class);
        S3Client s3 = mock(S3Client.class);
        StorageService storage = new StorageService(presigner, s3);
        ReflectionTestUtils.setField(storage, "bucket", "oep-bucket");
        ReflectionTestUtils.setField(storage, "uploadUrlTtlSeconds", 900L);
        ReflectionTestUtils.setField(storage, "viewUrlTtlSeconds", 600L);
        ReflectionTestUtils.setField(storage, "cdnUrlTtlSeconds", 7200L);

        assertTrue(storage.newObjectKey("my video (1).mp4").startsWith("lesson-contents/"));
        assertTrue(storage.newSubtitleKey(UUID.randomUUID(), "vi sub.vtt").startsWith("subtitles/"));
        assertEquals(900L, storage.uploadUrlTtlSeconds());
        assertEquals(600L, storage.viewUrlTtlSeconds());

        // Blocked MIME & extension checks
        assertEquals(ErrorCode.VALIDATION_FAILED, assertThrows(BusinessException.class, () ->
                storage.presignUpload("lesson-contents/x/xss.svg", "image/svg+xml")).getCode());
        assertEquals(ErrorCode.VALIDATION_FAILED, assertThrows(BusinessException.class, () ->
                storage.initiateMultipartUpload("lesson-contents/x/payload.exe", "application/octet-stream")).getCode());

        PresignedPutObjectRequest putPresigned = mock(PresignedPutObjectRequest.class);
        when(putPresigned.url()).thenReturn(URI.create("https://minio.local/put").toURL());
        when(presigner.presignPutObject(any(PutObjectPresignRequest.class))).thenReturn(putPresigned);
        assertEquals("https://minio.local/put", storage.presignUpload("lesson-contents/1/doc.pdf", "application/pdf"));

        when(s3.createMultipartUpload(any(CreateMultipartUploadRequest.class)))
                .thenReturn(CreateMultipartUploadResponse.builder().uploadId("mp-1").build());
        assertEquals("mp-1", storage.initiateMultipartUpload("lesson-contents/1/vid.mp4", "video/mp4"));

        PresignedUploadPartRequest partPresigned = mock(PresignedUploadPartRequest.class);
        when(partPresigned.url()).thenReturn(URI.create("https://minio.local/part1").toURL());
        when(presigner.presignUploadPart(any(UploadPartPresignRequest.class))).thenReturn(partPresigned);
        assertEquals("https://minio.local/part1", storage.presignUploadPart("lesson-contents/1/vid.mp4", "mp-1", 1));

        storage.completeMultipartUpload("lesson-contents/1/vid.mp4", "mp-1", List.of(
                CompletedPart.builder().partNumber(2).eTag("e2").build(),
                CompletedPart.builder().partNumber(1).eTag("e1").build()));
        verify(s3).completeMultipartUpload(any(CompleteMultipartUploadRequest.class));

        storage.abortMultipartUpload("lesson-contents/1/vid.mp4", "mp-1");
        verify(s3).abortMultipartUpload(any(AbortMultipartUploadRequest.class));

        storage.putText("subtitles/1/a.vtt", "text/vtt", "WEBVTT\n\n");
        verify(s3).putObject(any(PutObjectRequest.class), any(RequestBody.class));

        when(s3.headObject(any(HeadObjectRequest.class)))
                .thenReturn(HeadObjectResponse.builder().contentLength(2048L).contentType("application/pdf").build());
        assertEquals(2048L, storage.objectSize("lesson-contents/1/doc.pdf"));
        assertEquals("application/pdf", storage.inspectObject("lesson-contents/1/doc.pdf").mimeType());

        storage.deleteObject("lesson-contents/1/doc.pdf");
        verify(s3).deleteObject(any(DeleteObjectRequest.class));

        assertThrows(IllegalArgumentException.class, () -> storage.deletePrefix("lesson-contents/bad"));
        when(s3.listObjectsV2(any(ListObjectsV2Request.class))).thenReturn(
                ListObjectsV2Response.builder()
                        .contents(S3Object.builder().key("hls/123/seg0.ts").build())
                        .isTruncated(false)
                        .build());
        storage.deletePrefix("hls/123");
        verify(s3).deleteObjects(any(DeleteObjectsRequest.class));

        when(s3.getObjectAsBytes(any(GetObjectRequest.class))).thenReturn(
                ResponseBytes.fromByteArray(GetObjectResponse.builder().build(), "WEBVTT".getBytes(StandardCharsets.UTF_8)));
        assertEquals("WEBVTT", storage.readText("subtitles/1/a.vtt"));

        PresignedGetObjectRequest getPresigned = mock(PresignedGetObjectRequest.class);
        when(getPresigned.url()).thenReturn(URI.create("https://minio.local/get").toURL());
        when(presigner.presignGetObject(any(GetObjectPresignRequest.class))).thenReturn(getPresigned);
        assertEquals("https://minio.local/get", storage.mediaViewUrl("avatars/u1.png"));

        CdnUrlSigner cdn = mock(CdnUrlSigner.class);
        when(cdn.enabled()).thenReturn(true);
        when(cdn.sign("hls/123/master.m3u8", 7200L)).thenReturn("https://cdn.local/hls/123/master.m3u8?sig=1");
        ReflectionTestUtils.setField(storage, "cdn", cdn);
        assertTrue(storage.mediaViewUrl("hls/123/master.m3u8").startsWith("https://cdn.local/"));
    }

    @Test
    @DisplayName("AdminLessonContentService and TranscodeRequester cover create, update, reorder, previewUrl, upload, multipart, retranscode, SRT->VTT subtitle upload/deactivation, and delete")
    void adminLessonContentServiceComprehensive() {
        EntityManager em = mock(EntityManager.class);
        TranscodeRequester transcodeRequester = new TranscodeRequester(QaTestSupport.springDefaultObjectMapper());
        ReflectionTestUtils.setField(transcodeRequester, "em", em);

        LessonRepository lessonRepo = mock(LessonRepository.class);
        LessonContentRepository contentRepo = mock(LessonContentRepository.class);
        UserRepository userRepo = mock(UserRepository.class);
        StorageService storageService = mock(StorageService.class);
        ContentChangeLogRepository changeLogRepo = mock(ContentChangeLogRepository.class);
        AiTutorIndexOutbox outbox = mock(AiTutorIndexOutbox.class);
        AdminLearningOutcomeService loService = mock(AdminLearningOutcomeService.class);

        AdminLessonContentService service = new AdminLessonContentService(
                transcodeRequester, lessonRepo, contentRepo, userRepo, storageService, changeLogRepo);
        ReflectionTestUtils.setField(service, "aiIndexOutbox", outbox);
        ReflectionTestUtils.setField(service, "learningOutcomeService", loService);
        ReflectionTestUtils.setField(service, "meters", new SimpleMeterRegistry());
        ReflectionTestUtils.setField(service, "uploadUrlTtlSeconds", 900L);

        UUID courseId = UUID.randomUUID();
        UUID lessonId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID loId = UUID.randomUUID();
        Course course = QaTestSupport.course(courseId, "DEV101", "Backend", CourseLifecycleStatus.DRAFT);
        CourseModule mod = new CourseModule();
        mod.setId(UUID.randomUUID());
        mod.setCourse(course);
        Lesson lesson = new Lesson();
        lesson.setId(lessonId);
        lesson.setModule(mod);
        lesson.setTitle("Lesson 1");
        LearningOutcome lo = new LearningOutcome();
        lo.setId(loId);
        lo.setCode("LO-1");

        User admin = QaTestSupport.user(adminId, "admin@oep.edu", UserRole.ADMIN, AccountStatus.ACTIVE);
        when(lessonRepo.findById(lessonId)).thenReturn(Optional.of(lesson));
        when(lessonRepo.existsById(lessonId)).thenReturn(true);
        when(userRepo.getReferenceById(adminId)).thenReturn(admin);
        when(userRepo.findById(adminId)).thenReturn(Optional.of(admin));
        when(loService.resolveForCourse(courseId, loId)).thenReturn(lo);
        when(contentRepo.saveAndFlush(any(LessonContent.class))).thenAnswer(inv -> {
            LessonContent c = inv.getArgument(0);
            if (c.getId() == null) c.setId(UUID.randomUUID());
            return c;
        });

        // Create TEXT, LINK, and VIDEO
        assertThrows(BusinessException.class, () -> service.create(lessonId, adminId,
                new CreateLessonContentRequest(ContentType.TEXT, "Blank", 1, "  ", null)));
        assertThrows(BusinessException.class, () -> service.create(lessonId, adminId,
                new CreateLessonContentRequest(ContentType.LINK, "Blank", 1, null, "  ")));

        var textResp = service.create(lessonId, adminId,
                new CreateLessonContentRequest(ContentType.TEXT, "Notes", 1, "Hello Markdown", null, loId));
        assertEquals(UploadStatus.AVAILABLE, textResp.uploadStatus());
        assertEquals("LO-1", textResp.learningOutcomeCode());

        var linkResp = service.create(lessonId, adminId,
                new CreateLessonContentRequest(ContentType.LINK, "Docs", 2, null, "https://docs.spring.io", null));
        assertEquals(UploadStatus.AVAILABLE, linkResp.uploadStatus());

        LessonContent video = new LessonContent();
        video.setId(UUID.randomUUID());
        video.setLesson(lesson);
        video.setContentType(ContentType.VIDEO);
        video.setTitle("Intro Video");
        video.setUploadStatus(UploadStatus.PENDING);
        when(contentRepo.findByIdForUpdate(video.getId())).thenReturn(Optional.of(video));
        when(contentRepo.findById(video.getId())).thenReturn(Optional.of(video));

        // Update & Reorder
        LessonContent textEntity = new LessonContent();
        textEntity.setId(textResp.id());
        textEntity.setLesson(lesson);
        textEntity.setContentType(ContentType.TEXT);
        textEntity.setUploadStatus(UploadStatus.AVAILABLE);
        when(contentRepo.findByIdForUpdate(textEntity.getId())).thenReturn(Optional.of(textEntity));
        service.update(textEntity.getId(), new UpdateLessonContentRequest("Updated Notes", 2, "Updated MD", null, loId));

        when(contentRepo.findByLesson_IdOrderByPositionAsc(lessonId)).thenReturn(List.of(textEntity, video));
        assertEquals(2, service.list(lessonId).size());
        assertEquals(2, service.reorder(lessonId, List.of(video.getId(), textEntity.getId())).size());

        // Single-PUT upload & completeUpload
        when(storageService.newObjectKey("lecture.mp4")).thenReturn("lesson-contents/vid/lecture.mp4");
        when(storageService.presignUpload("lesson-contents/vid/lecture.mp4", "video/mp4")).thenReturn("https://put-url");
        var uploadUrl = service.requestUploadUrl(video.getId(), new RequestUploadUrlRequest("lecture.mp4", "video/mp4", 1024L));
        assertEquals("lesson-contents/vid/lecture.mp4", uploadUrl.objectKey());

        when(storageService.objectSize("lesson-contents/vid/lecture.mp4")).thenReturn(1024L);
        var completedVid = service.completeUpload(video.getId(), new CompleteUploadRequest(1024L, 120));
        assertEquals(UploadStatus.AVAILABLE, completedVid.uploadStatus());
        assertEquals(TranscodeStatus.PENDING, completedVid.transcodeStatus());
        verify(em).persist(any());

        // Multipart initiate, refresh, abort, complete (replacement upload)
        when(storageService.newObjectKey("big.mp4")).thenReturn("lesson-contents/vid/big.mp4");
        when(storageService.initiateMultipartUpload("lesson-contents/vid/big.mp4", "video/mp4")).thenReturn("up-123");
        when(storageService.presignUploadPart(eq("lesson-contents/vid/big.mp4"), eq("up-123"), anyInt())).thenReturn("https://part-url");

        var mpInit = service.initiateMultipartUpload(video.getId(),
                new MultipartUploadDtos.InitiateMultipartRequest("big.mp4", "video/mp4", 20L * 1024 * 1024, 10L * 1024 * 1024));
        assertEquals(2, mpInit.totalParts());

        var refreshedPart = service.refreshMultipartPartUrl(video.getId(),
                new MultipartUploadDtos.RefreshPartUrlRequest("up-123", "lesson-contents/vid/big.mp4", 2));
        assertEquals(2, refreshedPart.partNumber());

        when(storageService.objectSize("lesson-contents/vid/big.mp4")).thenReturn(20L * 1024 * 1024);
        var mpDone = service.completeMultipartUpload(video.getId(),
                new MultipartUploadDtos.CompleteMultipartRequest("up-123", "lesson-contents/vid/big.mp4", 20L * 1024 * 1024, 600,
                        List.of(new MultipartUploadDtos.CompletedPartDto(1, "etag1"), new MultipartUploadDtos.CompletedPartDto(2, "etag2"))));
        assertEquals("big.mp4", mpDone.fileName());

        // Retranscode & previewUrl
        video.setTranscodeStatus(TranscodeStatus.READY);
        video.setVttStorageKey("subtitles/" + video.getId() + "/1/sub.vtt");
        when(storageService.presignView(anyString())).thenReturn("https://view-url");
        when(storageService.viewUrlTtlSeconds()).thenReturn(600L);
        var preview = service.previewUrl(video.getId(), adminId);
        assertNotNull(preview.hlsUrl());
        assertTrue(preview.watermarkText().contains("admin@oep.edu"));

        service.retranscode(video.getId());

        // Subtitle request, SRT->WebVTT conversion, AI Tutor deactivation, and deleteSubtitle
        String rawSubKey = "subtitles/" + video.getId() + "/raw/captions.srt";
        String convertedKey = "subtitles/" + video.getId() + "/conv/captions.vtt";
        when(storageService.newSubtitleKey(eq(video.getId()), anyString())).thenReturn(rawSubKey).thenReturn(convertedKey);
        when(storageService.presignUpload(eq(rawSubKey), anyString())).thenReturn("https://put-sub");
        assertNotNull(service.requestSubtitleUploadUrl(video.getId(), new RequestUploadUrlRequest("captions.srt", "text/plain", 512L)));

        when(storageService.inspectObject(rawSubKey)).thenReturn(new StorageService.StoredObjectInfo(128L, "text/plain"));
        when(storageService.readText(rawSubKey)).thenReturn("1\r\n00:00:01,000 --> 00:00:04,500\r\nXin chao\r\n");

        RestClient.Builder realAiBuilder = RestClient.builder().baseUrl("http://ai.local");
        MockRestServiceServer mockAi = MockRestServiceServer.bindTo(realAiBuilder).build();
        RestClient boundAiClient = realAiBuilder.build();
        RestClient.Builder rcBuilder = mock(RestClient.Builder.class);
        when(rcBuilder.baseUrl(anyString())).thenReturn(rcBuilder);
        when(rcBuilder.requestFactory(any())).thenReturn(rcBuilder);
        when(rcBuilder.build()).thenReturn(boundAiClient);
        AiTutorAssertionIssuer issuer = mock(AiTutorAssertionIssuer.class);
        when(issuer.issueIndexer(any())).thenReturn("idx-jwt");
        ReflectionTestUtils.setField(service, "aiTutorEnabled", true);
        ReflectionTestUtils.setField(service, "aiTutorBaseUrl", "http://ai.local");
        ReflectionTestUtils.setField(service, "aiAssertionIssuer", issuer);
        ReflectionTestUtils.setField(service, "restClientBuilder", rcBuilder);

        mockAi.expect(requestTo("http://ai.local/internal/v1/ai/sources/" + video.getId() + "/deactivate"))
                .andRespond(withStatus(HttpStatus.NO_CONTENT));
        mockAi.expect(requestTo("http://ai.local/internal/v1/ai/sources/" + video.getId() + "/deactivate"))
                .andRespond(withStatus(HttpStatus.NO_CONTENT));

        var subDone = service.completeSubtitleUpload(video.getId(),
                new AdminLessonContentService.CompleteSubtitleRequest(rawSubKey, "captions.srt", 128L));
        assertEquals("captions.srt", subDone.vttFileName());
        verify(storageService).putText(eq(convertedKey), eq("text/vtt"), contains("WEBVTT"));

        var subDeleted = service.deleteSubtitle(video.getId());
        assertNull(subDeleted.vttFileName());
        mockAi.verify();

        // Delete content cleans up storage keys
        video.setHlsPrefix("hls/" + video.getId());
        service.delete(video.getId());
        verify(contentRepo).deleteById(video.getId());
        verify(storageService).deletePrefix("hls/" + video.getId());
    }

    @Test
    @DisplayName("StudentCourseContentService and StreamHeartbeatService cover outline, fair-use quota, completion rules, YouTube telemetry, and single-stream lock")
    @SuppressWarnings("unchecked")
    void studentCourseContentAndStreamHeartbeatCoverage() throws Exception {
        CourseRepository courseRepo = mock(CourseRepository.class);
        CourseModuleRepository moduleRepo = mock(CourseModuleRepository.class);
        LessonRepository lessonRepo = mock(LessonRepository.class);
        LessonContentRepository contentRepo = mock(LessonContentRepository.class);
        LessonProgressRepository progressRepo = mock(LessonProgressRepository.class);
        LessonAccessService lessonAccess = mock(LessonAccessService.class);
        EnrollmentRepository enrollmentRepo = mock(EnrollmentRepository.class);
        EnrollmentAccessService enrollmentAccess = mock(EnrollmentAccessService.class);
        CourseInstructorRepository ciRepo = mock(CourseInstructorRepository.class);
        StorageService storageService = mock(StorageService.class);
        LessonCompletionRuleRepository ruleRepo = mock(LessonCompletionRuleRepository.class);
        QuizRepository quizRepo = mock(QuizRepository.class);
        QuizAttemptRepository attemptRepo = mock(QuizAttemptRepository.class);
        QuizResultRepository resultRepo = mock(QuizResultRepository.class);
        QuizQuestionRepository qqRepo = mock(QuizQuestionRepository.class);
        AssignmentRepository assignRepo = mock(AssignmentRepository.class);
        AssignmentSubmissionRepository subRepo = mock(AssignmentSubmissionRepository.class);
        TuitionPaymentService tuitionService = mock(TuitionPaymentService.class);
        CourseCompletionService completionService = mock(CourseCompletionService.class);
        UserRepository userRepo = mock(UserRepository.class);
        FastTrackEvaluationService fastTrack = mock(FastTrackEvaluationService.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        VideoHeartbeatLogRepository hbRepo = mock(VideoHeartbeatLogRepository.class);
        ObjectMapper mapper = QaTestSupport.springDefaultObjectMapper();

        StudentCourseContentService studentContent = new StudentCourseContentService(
                courseRepo, moduleRepo, lessonRepo, contentRepo, progressRepo, lessonAccess,
                enrollmentRepo, enrollmentAccess, ciRepo, storageService, ruleRepo,
                quizRepo, attemptRepo, resultRepo, qqRepo, assignRepo, subRepo,
                tuitionService, completionService, userRepo, fastTrack, redis, hbRepo);

        StreamHeartbeatService heartbeatService = new StreamHeartbeatService(
                redis, mapper, studentContent, contentRepo, enrollmentRepo, userRepo, hbRepo, progressRepo);
        ReflectionTestUtils.setField(heartbeatService, "fastTrackEvaluation", fastTrack);

        UUID courseId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        UUID lessonId = UUID.randomUUID();
        UUID contentId = UUID.randomUUID();

        Course course = QaTestSupport.course(courseId, "ALG101", "Algorithms", CourseLifecycleStatus.PUBLISHED);
        course.setFeeAmount(BigDecimal.valueOf(500_000));
        User student = QaTestSupport.user(studentId, "learner@oep.edu", UserRole.STUDENT, AccountStatus.ACTIVE);
        Enrollment enrollment = QaTestSupport.enrollment(UUID.randomUUID(), course, student, EnrollmentStatus.ACTIVE);

        CourseModule mod = new CourseModule();
        mod.setId(UUID.randomUUID());
        mod.setCourse(course);
        mod.setTitle("Mod 1");
        mod.setPosition(1);

        LearningOutcome lo = new LearningOutcome();
        lo.setId(UUID.randomUUID());
        lo.setCode("LO-ALG");
        lo.setBloomLevel(BloomLevel.APPLY);

        Lesson lesson = new Lesson();
        lesson.setId(lessonId);
        lesson.setModule(mod);
        lesson.setTitle("Sorting");
        lesson.setRequired(true);
        lesson.setLearningOutcome(lo);

        LessonContent videoContent = new LessonContent();
        videoContent.setId(contentId);
        videoContent.setLesson(lesson);
        videoContent.setContentType(ContentType.VIDEO);
        videoContent.setUploadStatus(UploadStatus.AVAILABLE);
        videoContent.setTranscodeStatus(TranscodeStatus.READY);
        videoContent.setObjectKey("lesson-contents/v/sort.mp4");
        videoContent.setDurationSeconds(100);

        when(enrollmentAccess.requireReadableEnrollment(courseId, studentId)).thenReturn(enrollment);
        when(enrollmentAccess.requireActiveEnrollment(courseId, studentId)).thenReturn(enrollment);
        when(courseRepo.findById(courseId)).thenReturn(Optional.of(course));
        when(fastTrack.evaluate(enrollment)).thenReturn(FastTrackEvaluationService.Evaluation.EMPTY);
        when(lessonAccess.readableLessonIds(enrollment)).thenReturn(List.of(lessonId));
        when(moduleRepo.findByCourse_IdOrderByPositionAsc(courseId)).thenReturn(List.of(mod));
        when(lessonRepo.findByModule_IdOrderByPositionAsc(mod.getId())).thenReturn(List.of(lesson));
        when(lessonRepo.findById(lessonId)).thenReturn(Optional.of(lesson));
        when(lessonRepo.countByModule_Id(mod.getId())).thenReturn(1L);
        when(contentRepo.findByLesson_IdOrderByPositionAsc(lessonId)).thenReturn(List.of(videoContent));
        when(contentRepo.findById(contentId)).thenReturn(Optional.of(videoContent));
        when(userRepo.findById(studentId)).thenReturn(Optional.of(student));
        when(userRepo.getReferenceById(studentId)).thenReturn(student);

        LessonCompletionRule rule = new LessonCompletionRule();
        rule.setLesson(lesson);
        rule.setMinimumTimeSeconds(10);
        rule.setMinVideoPercentage(BigDecimal.valueOf(80));
        rule.setRequireDocRead(true);
        rule.setRequireQuiz(true);
        rule.setRequireAssignment(true);
        when(ruleRepo.findByLesson_Id(lessonId)).thenReturn(Optional.of(rule));

        // Outline & getContentViewUrl & myProgress
        var outline = studentContent.getOutline(courseId, studentId);
        assertEquals(1, outline.modules().size());
        assertEquals("LO-ALG", outline.modules().get(0).lessons().get(0).learningOutcomeCode());

        when(storageService.mediaViewUrl("lesson-contents/v/sort.mp4")).thenReturn("https://cdn/sort.mp4");
        when(storageService.viewUrlTtlSeconds()).thenReturn(600L);
        var viewUrl = studentContent.getContentViewUrl(contentId, studentId, "STUDENT");
        assertTrue(viewUrl.watermarkText().contains("learner@oep.edu"));

        when(enrollmentRepo.findByStudentIdOrderByEnrolledAtDesc(studentId)).thenReturn(List.of(enrollment));
        when(tuitionService.totalPaid(enrollment.getId())).thenReturn(BigDecimal.valueOf(500_000));
        when(tuitionService.status(any(), any())).thenReturn(PaymentStatus.PAID);
        assertEquals(1, studentContent.myProgress(studentId).size());

        // StreamHeartbeatService: active heartbeat + stream lock takeover detection + archived quota
        when(enrollmentRepo.findByCourseIdAndStudentId(courseId, studentId)).thenReturn(Optional.of(enrollment));
        when(progressRepo.findByEnrollmentIdAndLessonId(enrollment.getId(), lessonId)).thenReturn(Optional.empty());

        var hbResp = heartbeatService.recordHeartbeat(studentId, "STUDENT",
                new StreamHeartbeatService.HeartbeatRequest(lessonId, contentId, "dev-1", "sess-1", 25, 15, false), null);
        assertTrue(hbResp.active());
        verify(hbRepo).saveAndFlush(any(VideoHeartbeatLog.class));
        verify(progressRepo).save(any(LessonProgress.class));

        // Concurrent stream from another session without forceTakeover -> STREAM_TAKEN_OVER
        String existingLock = mapper.writeValueAsString(
                new StreamHeartbeatService.StreamLockPayload("dev-1", "sess-1", contentId, Instant.now()));
        when(valueOps.get(StreamHeartbeatService.LOCK_PREFIX + studentId)).thenReturn(existingLock);
        assertEquals(ErrorCode.STREAM_TAKEN_OVER, assertThrows(BusinessException.class, () ->
                heartbeatService.recordHeartbeat(studentId, "STUDENT",
                        new StreamHeartbeatService.HeartbeatRequest(lessonId, contentId, "dev-2", "sess-2", 30, 10, false), null)).getCode());
        assertEquals(ErrorCode.STREAM_TAKEN_OVER, assertThrows(BusinessException.class, () ->
                heartbeatService.assertStreamOwnerIfPresent(studentId, "sess-2")).getCode());

        // Archived fair-use quota warning & exceeded
        enrollment.setStatus(EnrollmentStatus.ARCHIVED_STATIC);
        when(valueOps.get(startsWith("archived:watch:"))).thenReturn("54000");
        assertEquals(ErrorCode.ARCHIVED_FAIR_USE_EXCEEDED, assertThrows(BusinessException.class, () ->
                studentContent.assertArchivedFairUseAllowed(studentId)).getCode());

        // Completion rules enforcement on ACTIVE enrollment
        enrollment.setStatus(EnrollmentStatus.ACTIVE);
        LessonProgress prog = new LessonProgress();
        prog.setEnrollment(enrollment);
        prog.setLesson(lesson);
        prog.setStartedAt(Instant.now().minusSeconds(120));
        prog.setWatchedPercent(90);
        when(progressRepo.findByEnrollmentIdAndLessonId(enrollment.getId(), lessonId)).thenReturn(Optional.of(prog));

        studentContent.markDocRead(lessonId, studentId);
        assertNotNull(prog.getDocReadAt());

        Quiz miniQuiz = QaTestSupport.quiz(UUID.randomUUID(), course, QuizType.MINI_QUIZ, 300, 3);
        QuizAttempt qa = QaTestSupport.attempt(UUID.randomUUID(), miniQuiz, enrollment, QuizAttemptStatus.GRADED, Instant.now());
        QuizQuestion qq = new QuizQuestion();
        qq.setPoints(BigDecimal.TEN);
        QuizResult qr = new QuizResult();
        qr.setFinalScore(BigDecimal.valueOf(8));
        when(quizRepo.findByLesson_Id(lessonId)).thenReturn(List.of(miniQuiz));
        when(attemptRepo.findByQuiz_IdAndEnrollment_IdOrderByAttemptNumberAsc(miniQuiz.getId(), enrollment.getId()))
                .thenReturn(List.of(qa));
        when(qqRepo.findByQuiz_IdOrderByPositionAsc(miniQuiz.getId())).thenReturn(List.of(qq));
        when(resultRepo.findByAttempt_Id(qa.getId())).thenReturn(Optional.of(qr));

        Assignment assign = new Assignment();
        assign.setId(UUID.randomUUID());
        when(assignRepo.findByLesson_Id(lessonId)).thenReturn(List.of(assign));
        when(subRepo.existsByAssignment_IdAndEnrollment_Id(assign.getId(), enrollment.getId())).thenReturn(true);

        studentContent.updateLessonProgress(lessonId, studentId, LessonProgressStatus.COMPLETED);
        assertEquals(LessonProgressStatus.COMPLETED, prog.getStatus());
        verify(completionService).tryAutoComplete(courseId, studentId);

        // YouTube progress telemetry
        LessonContent yt = new LessonContent();
        yt.setLesson(lesson);
        yt.setContentType(ContentType.LINK);
        yt.setUploadStatus(UploadStatus.AVAILABLE);
        yt.setExternalUrl("https://www.youtube.com/watch?v=abc123");
        when(contentRepo.findByLesson_IdOrderByPositionAsc(lessonId)).thenReturn(List.of(yt));
        studentContent.reportVideoProgress(lessonId, studentId, 95);
        assertEquals(95, prog.getWatchedPercent());
    }

    @Test
    @DisplayName("CourseMessageService and ContentIssueFlagService cover Q&A threads, attachments, instructor flags, optimistic version guard, and admin resolution")
    @SuppressWarnings("unchecked")
    void courseMessageAndContentIssueFlagCoverage() {
        // --- CourseMessageService ---
        CourseRepository courseRepo = mock(CourseRepository.class);
        CourseChannelRepository channelRepo = mock(CourseChannelRepository.class);
        MessageRepository messageRepo = mock(MessageRepository.class);
        EnrollmentRepository enrollmentRepo = mock(EnrollmentRepository.class);
        CourseInstructorRepository ciRepo = mock(CourseInstructorRepository.class);
        UserRepository userRepo = mock(UserRepository.class);
        UserProfileRepository profileRepo = mock(UserProfileRepository.class);
        LessonRepository lessonRepo = mock(LessonRepository.class);
        EventNotifier notifier = mock(EventNotifier.class);
        MessageAttachmentRepository attachRepo = mock(MessageAttachmentRepository.class);
        StorageService storage = mock(StorageService.class);

        CourseMessageService msgService = new CourseMessageService(
                courseRepo, channelRepo, messageRepo, enrollmentRepo, ciRepo,
                userRepo, profileRepo, lessonRepo, notifier, attachRepo, storage);

        UUID courseId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        UUID instructorId = UUID.randomUUID();
        UUID lessonId = UUID.randomUUID();
        Course course = QaTestSupport.course(courseId, "WEB101", "Web Dev", CourseLifecycleStatus.PUBLISHED);
        User student = QaTestSupport.user(studentId, "s@oep.edu", UserRole.STUDENT, AccountStatus.ACTIVE);
        User instructor = QaTestSupport.user(instructorId, "inst@oep.edu", UserRole.INSTRUCTOR, AccountStatus.ACTIVE);
        Enrollment enr = QaTestSupport.enrollment(UUID.randomUUID(), course, student, EnrollmentStatus.ACTIVE);

        CourseModule mod = new CourseModule();
        mod.setCourse(course);
        Lesson lesson = new Lesson();
        lesson.setId(lessonId);
        lesson.setModule(mod);

        CourseInstructor ci = new CourseInstructor();
        ci.setCourse(course);
        ci.setInstructor(instructor);

        when(courseRepo.findById(courseId)).thenReturn(Optional.of(course));
        when(enrollmentRepo.findByCourseIdAndStudentId(courseId, studentId)).thenReturn(Optional.of(enr));
        when(ciRepo.findByCourse_Id(courseId)).thenReturn(List.of(ci));
        when(lessonRepo.findById(lessonId)).thenReturn(Optional.of(lesson));
        when(userRepo.getReferenceById(studentId)).thenReturn(student);
        when(userRepo.findById(studentId)).thenReturn(Optional.of(student));
        when(channelRepo.findByCourse_Id(courseId)).thenReturn(Optional.empty());
        when(channelRepo.save(any(CourseChannel.class))).thenAnswer(inv -> {
            CourseChannel c = inv.getArgument(0);
            c.setId(UUID.randomUUID());
            return c;
        });
        when(messageRepo.saveAndFlush(any(Message.class))).thenAnswer(inv -> {
            Message m = inv.getArgument(0);
            m.setId(UUID.randomUUID());
            return m;
        });

        // Validation: negative videoTimestampSeconds or missing lessonId
        assertThrows(BusinessException.class, () -> msgService.post(courseId, studentId, "STUDENT", "Hi", null, 30));

        var posted = msgService.post(courseId, studentId, "STUDENT", "Question at 0:45", lessonId, 45);
        assertEquals(45, posted.videoTimestampSeconds());
        verify(notifier).publish(any());

        CourseChannel ch = new CourseChannel();
        ch.setId(UUID.randomUUID());
        ch.setCourse(course);
        Message savedMsg = new Message();
        savedMsg.setId(posted.id());
        savedMsg.setChannel(ch);
        savedMsg.setSender(student);
        savedMsg.setContent("Question at 0:45");
        when(channelRepo.findByCourse_Id(courseId)).thenReturn(Optional.of(ch));
        when(messageRepo.findByChannel_IdAndLessonIsNullOrderByCreatedAtAsc(ch.getId())).thenReturn(List.of(savedMsg));
        assertEquals(1, msgService.list(courseId, studentId, "STUDENT", null).size());

        // Attachments
        when(messageRepo.findById(savedMsg.getId())).thenReturn(Optional.of(savedMsg));
        when(messageRepo.findByIdForUpdate(savedMsg.getId())).thenReturn(Optional.of(savedMsg));
        assertThrows(BusinessException.class, () -> msgService.requestAttachmentUpload(
                courseId, savedMsg.getId(), studentId, "STUDENT", "virus.exe", "application/octet-stream", 100));

        when(storage.newObjectKey("screen.png")).thenReturn("lesson-contents/u/screen.png");
        when(storage.presignUpload(anyString(), eq("image/png"))).thenReturn("https://put-att");
        var attUp = msgService.requestAttachmentUpload(
                courseId, savedMsg.getId(), studentId, "STUDENT", "screen.png", "image/png", 2048);
        assertTrue(attUp.objectKey().startsWith("message-attachments/" + courseId + "/" + savedMsg.getId() + "/"));

        when(storage.inspectObject(attUp.objectKey())).thenReturn(new StorageService.StoredObjectInfo(2048L, "image/png"));
        msgService.confirmAttachment(courseId, savedMsg.getId(), studentId, "STUDENT", attUp.objectKey(), "screen.png", "image/png", 2048);
        verify(attachRepo).save(any(MessageAttachment.class));

        // --- ContentIssueFlagService ---
        ContentIssueFlagRepository flagRepo = mock(ContentIssueFlagRepository.class);
        QuizRepository quizRepo = mock(QuizRepository.class);
        AssignmentRepository assignRepo = mock(AssignmentRepository.class);
        TeacherAccessService teacherAccess = mock(TeacherAccessService.class);
        AuditLogService audit = mock(AuditLogService.class);
        EntityManager em = mock(EntityManager.class);

        ContentIssueFlagService flagService = new ContentIssueFlagService(
                flagRepo, courseRepo, lessonRepo, mock(LessonContentRepository.class), quizRepo, assignRepo,
                userRepo, profileRepo, teacherAccess, notifier, audit);
        ReflectionTestUtils.setField(flagService, "em", em);

        assertThrows(BusinessException.class, () -> flagService.createFlag(
                courseId, studentId, "STUDENT",
                new CreateContentFlagRequest(ContentFlagTargetType.LESSON, lessonId, ContentFlagCategory.CONTENT_ERROR, "Typo")));

        User admin = QaTestSupport.user(UUID.randomUUID(), "admin@oep.edu", UserRole.ADMIN, AccountStatus.ACTIVE);
        when(userRepo.getReferenceById(instructorId)).thenReturn(instructor);
        when(userRepo.findById(instructorId)).thenReturn(Optional.of(instructor));
        when(userRepo.findByRoleAndAccountStatus(UserRole.ADMIN, AccountStatus.ACTIVE)).thenReturn(List.of(admin));
        when(flagRepo.saveAndFlush(any(ContentIssueFlag.class))).thenAnswer(inv -> {
            ContentIssueFlag f = inv.getArgument(0);
            if (f.getId() == null) f.setId(UUID.randomUUID());
            return f;
        });

        // RUBRIC target validation via EntityManager query
        UUID rubricId = UUID.randomUUID();
        TypedQuery<UUID> rubricQuery = mock(TypedQuery.class);
        when(em.createQuery(contains("from AssignmentRubricCriterion"), eq(UUID.class))).thenReturn(rubricQuery);
        when(rubricQuery.setParameter("id", rubricId)).thenReturn(rubricQuery);
        when(rubricQuery.getResultList()).thenReturn(List.of(courseId));

        var createdFlag = flagService.createFlag(courseId, instructorId, "INSTRUCTOR",
                new CreateContentFlagRequest(ContentFlagTargetType.RUBRIC, rubricId, ContentFlagCategory.RUBRIC_ISSUE, "  Needs update  "));
        assertEquals(ContentFlagStatus.OPEN, createdFlag.status());

        ContentIssueFlag flagEntity = new ContentIssueFlag();
        flagEntity.setId(createdFlag.id());
        flagEntity.setCourse(course);
        flagEntity.setTargetType(ContentFlagTargetType.RUBRIC);
        flagEntity.setTargetId(rubricId);
        flagEntity.setReportedBy(instructor);
        flagEntity.setCategory(ContentFlagCategory.RUBRIC_ISSUE);
        flagEntity.setDescription("Needs update");
        flagEntity.setStatus(ContentFlagStatus.OPEN);
        flagEntity.setVersion(2L);

        when(flagRepo.findByCourse_IdOrderByCreatedAtDesc(courseId)).thenReturn(List.of(flagEntity));
        assertEquals(1, flagService.listForInstructor(courseId, instructorId, "INSTRUCTOR").size());

        when(flagRepo.findFiltered(courseId, ContentFlagStatus.OPEN)).thenReturn(List.of(flagEntity));
        assertEquals(1, flagService.listForAdmin(courseId, ContentFlagStatus.OPEN).size());

        when(flagRepo.findById(flagEntity.getId())).thenReturn(Optional.of(flagEntity));
        assertEquals(ErrorCode.STALE_VERSION, assertThrows(BusinessException.class, () ->
                flagService.resolveFlag(flagEntity.getId(), admin.getId(),
                        new ResolveContentFlagRequest(ContentFlagStatus.RESOLVED, "Fixed", 1L))).getCode());

        when(userRepo.getReferenceById(admin.getId())).thenReturn(admin);
        var resolvedFlag = flagService.resolveFlag(flagEntity.getId(), admin.getId(),
                new ResolveContentFlagRequest(ContentFlagStatus.RESOLVED, "Updated rubric weights", 2L));
        assertEquals(ContentFlagStatus.RESOLVED, resolvedFlag.status());
    }
}
