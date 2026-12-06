package com.oep.corelms;

import com.oep.corelms.config.MinioBucketInitializer;
import com.oep.corelms.dto.admin.*;
import com.oep.corelms.repository.*;
import com.oep.corelms.security.JwtTokenService;
import com.oep.corelms.service.*;
import com.oep.coremodel.entity.course.Subject;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.registration.CourseInviteCode;
import com.oep.coremodel.enums.*;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import java.math.BigDecimal;
import java.net.URI;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "oep.storage.endpoint=http://localhost:9000",
        "oep.storage.access-key=oep",
        "oep.storage.secret-key=oep_secret",
        "oep.storage.bucket=oep-content",
        "spring.rabbitmq.listener.simple.auto-startup=false"
})
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
class Wave2AuthoringAndWorkerTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.14");

    @MockBean
    private MinioBucketInitializer minioBucketInitializer;

    @MockBean
    private S3Client s3Client;

    @MockBean
    private S3Presigner s3Presigner;

    @DynamicPropertySource
    static void dbProps(DynamicPropertyRegistry registry) {
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("oep.datasource.primary.jdbc-url", POSTGRES::getJdbcUrl);
        registry.add("oep.datasource.primary.username", POSTGRES::getUsername);
        registry.add("oep.datasource.primary.password", POSTGRES::getPassword);
        registry.add("oep.datasource.replica.jdbc-url", POSTGRES::getJdbcUrl);
        registry.add("oep.datasource.replica.username", POSTGRES::getUsername);
        registry.add("oep.datasource.replica.password", POSTGRES::getPassword);
    }

    @Autowired MockMvc mvc;
    @Autowired JwtTokenService jwtTokenService;
    @Autowired UserRepository users;
    @Autowired SubjectRepository subjects;
    @Autowired CourseRepository courses;
    @Autowired AdminUserService adminUserService;
    @Autowired AdminCourseService courseService;
    @Autowired AdminCourseInstructorService courseInstructorService;
    @Autowired AdminLearningOutcomeService loService;
    @Autowired AdminModuleService moduleService;
    @Autowired AdminLessonService lessonService;
    @Autowired AdminLessonContentService contentService;
    @Autowired AdminQuizService quizService;
    @Autowired AdminQuizQuestionService quizQuestionService;
    @Autowired QuestionBankTransferService bankTransferService;
    @Autowired AdminAssignmentService assignmentService;
    @Autowired AdminRubricService rubricService;
    @Autowired CoursePublishValidationService publishValidationService;
    @Autowired AdminCourseImportService importService;
    @Autowired StorageService storageService;
    @Autowired BulkEnrollRowService bulkEnrollRowService;
    @Autowired LessonContentRepository lessonContents;
    @Autowired LessonCompletionRuleRepository completionRules;
    @Autowired CourseInviteCodeRepository inviteCodes;
    @Autowired EnrollmentRepository enrollments;
    @Autowired OutboxEventRepository outboxEvents;
    @Autowired AuditLogRepository auditLogs;

    private User adminUser() {
        return users.findAll().stream()
                .filter(u -> u.getRole() == UserRole.ADMIN)
                .findFirst().orElseThrow();
    }

    private UUID adminId() {
        return adminUser().getId();
    }

    private Subject newSubject(String prefix) {
        Subject s = new Subject();
        s.setName(prefix + "-" + UUID.randomUUID());
        return subjects.save(s);
    }

    private String adminBearer() {
        return "Bearer " + jwtTokenService.issueAccessToken(adminUser(), false);
    }

    @Test
    void learningOutcomesRubricQuizTypesAndTwoLayerPublishValidation() throws Exception {
        UUID admin = adminId();
        Subject sub = newSubject("W2Pub");

        // Default learningMode = SEQUENTIAL and accessPeriodDays persisted
        CourseResponse course = courseService.create(admin, new CreateCourseRequest(
                sub.getId(), "Wave 2 Authoring", "Desc", 30, null, null,
                null, BigDecimal.ZERO, 50, 70, 90));
        assertEquals(LearningMode.SEQUENTIAL, course.learningMode());
        assertEquals(90, course.accessPeriodDays());

        // Layer 1a: empty course fails publish validation & updateStatus(PUBLISHED)
        var initialVal = publishValidationService.validate(course.id());
        assertFalse(initialVal.valid());
        assertTrue(initialVal.errors().stream().anyMatch(e -> "COURSE_NO_MODULES".equals(e.code())));
        assertTrue(initialVal.errors().stream().anyMatch(e -> "COURSE_NO_LESSONS".equals(e.code())));
        assertTrue(initialVal.errors().stream().anyMatch(e -> "COURSE_NO_AVAILABLE_CONTENT".equals(e.code())));
        var pubErr = assertThrows(BusinessException.class,
                () -> courseService.updateStatus(course.id(), CourseLifecycleStatus.PUBLISHED));
        assertEquals(ErrorCode.PUBLISH_VALIDATION_FAILED, pubErr.getCode());
        assertNotNull(pubErr.getDetails());

        // Learning Outcomes CRUD + duplicate code rejection + reorder via HTTP
        LearningOutcomeResponse lo1 = loService.create(course.id(), new CreateLearningOutcomeRequest(
                "LO-1", "Hiểu cơ bản", "Mô tả", BloomLevel.UNDERSTAND, 0));
        LearningOutcomeResponse lo2 = loService.create(course.id(), new CreateLearningOutcomeRequest(
                "LO-2", "Vận dụng", null, BloomLevel.APPLY, 1));
        assertThrows(BusinessException.class, () -> loService.create(course.id(),
                new CreateLearningOutcomeRequest("lo-1", "Dup", null, BloomLevel.REMEMBER, 2)));

        mvc.perform(patch("/api/admin/courses/{courseId}/learning-outcomes/reorder", course.id())
                        .header("Authorization", adminBearer())
                        .contentType("application/json")
                        .content("{\"orderedIds\":[\"" + lo2.id() + "\",\"" + lo1.id() + "\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].code").value("LO-2"))
                .andExpect(jsonPath("$[1].code").value("LO-1"));

        // Structure + linked LO on Lesson & LessonContent
        var m1 = moduleService.create(course.id(), new CreateModuleRequest("M1", "Desc", 0));
        var l1 = lessonService.create(m1.id(), new CreateLessonRequest("L1", "D", 0, true, lo1.id()));
        var l2 = lessonService.create(m1.id(), new CreateLessonRequest("L2", "D", 1, true, null));
        assertEquals(lo1.id(), l1.learningOutcomeId());
        var c1 = contentService.create(l1.id(), admin, new CreateLessonContentRequest(
                ContentType.TEXT, "Doc 1", 0, "Body", null, lo2.id()));
        assertEquals(lo2.id(), c1.learningOutcomeId());

        // Quiz types & weights + Assignment & Rubric CRUD
        QuizResponse preTest = quizService.create(course.id(), admin, new CreateQuizRequest(
                "Pre-test", null, l1.id(), 600, null, 1, QuizGradingPolicy.HIGHEST,
                false, false, true, false, null, QuizType.PRE_TEST, null));
        QuizResponse miniQuiz = quizService.create(course.id(), admin, new CreateQuizRequest(
                "Mini Quiz", null, l1.id(), 600, null, 3, QuizGradingPolicy.HIGHEST,
                false, false, true, false, null, QuizType.MINI_QUIZ, null));
        QuizResponse defaultQuiz = quizService.create(course.id(), admin, new CreateQuizRequest(
                "Post Test", null, l2.id(), 600, null, 2, QuizGradingPolicy.HIGHEST,
                false, false, true, false, null));
        assertEquals(QuizType.POST_TEST, defaultQuiz.quizType());

        AssignmentResponse assignment = assignmentService.create(course.id(), admin, new CreateAssignmentRequest(
                "Bài tập 1", "Làm bài", l2.id(), null, 1, false, true, true,
                new BigDecimal("100.00"), true, new BigDecimal("40.00")));
        assertEquals(new BigDecimal("40.00"), assignment.weightPercent());

        mvc.perform(put("/api/admin/assignments/{id}/rubric", assignment.id())
                        .header("Authorization", adminBearer())
                        .contentType("application/json")
                        .content("[{\"title\":\"Lập luận\",\"description\":\"Rõ ràng\",\"maxPoints\":60},"
                                + "{\"title\":\"Trình bày\",\"description\":null,\"maxPoints\":40}]"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].position").value(0))
                .andExpect(jsonPath("$[1].position").value(1));
        assertEquals(2, rubricService.list(assignment.id()).size());
        assertTrue(auditLogs.findAll().stream().anyMatch(a -> "UPDATE_ASSIGNMENT_RUBRIC".equals(a.getAction())));

        // Partial weight (assignment has 40%, defaultQuiz has null) + <2 instructors + Layer 2 LO errors
        var midVal = publishValidationService.validate(course.id());
        assertFalse(midVal.valid());
        assertTrue(midVal.errors().stream().anyMatch(e -> "WEIGHT_MISSING".equals(e.code())));
        assertTrue(midVal.errors().stream().anyMatch(e -> "INSUFFICIENT_INSTRUCTORS".equals(e.code())));
        assertTrue(midVal.errors().stream().anyMatch(e -> "LO_INSUFFICIENT_MINI_QUIZ_QUESTIONS".equals(e.code())));
        assertTrue(midVal.errors().stream().anyMatch(e -> "LO_MISSING_OFFICIAL_QUESTION".equals(e.code())));

        // Fix weights: defaultQuiz = 60% -> sum = 100%
        quizService.update(defaultQuiz.id(), new UpdateQuizRequest(
                defaultQuiz.title(), null, l2.id(), 600, null, 2, QuizGradingPolicy.HIGHEST,
                false, false, true, false, null, defaultQuiz.version(), QuizType.POST_TEST, new BigDecimal("60.00")));

        // Add 1 instructor on this course + 1 active instructor on ANOTHER course in the same Subject -> 2 distinct ACTIVE!
        var gv1 = adminUserService.createTeacher(new CreateTeacherRequest("gv1-" + UUID.randomUUID() + "@oep.local", "GV 1"));
        var gv2 = adminUserService.createTeacher(new CreateTeacherRequest("gv2-" + UUID.randomUUID() + "@oep.local", "GV 2"));
        courseInstructorService.assign(course.id(), gv1.userId(), admin);
        CourseResponse siblingCourse = courseService.create(admin, new CreateCourseRequest(
                sub.getId(), "Sibling Course", null, null, null, null, null, null, null, null, null));
        courseInstructorService.assign(siblingCourse.id(), gv2.userId(), admin);

        // Add 3 MINI_QUIZ questions + 1 POST_TEST question for each LO (with BloomLevel)
        var opts = List.of(new OptionInput("Đúng", true, 1), new OptionInput("Sai", false, 2));
        for (LearningOutcomeResponse lo : List.of(lo1, lo2)) {
            for (int i = 0; i < 3; i++) {
                var added = quizQuestionService.addQuestion(miniQuiz.id(), admin, new AddQuestionRequest(
                        QuestionType.SINGLE_CHOICE, "Mini " + lo.code() + " #" + i, null, opts, i,
                        BigDecimal.ONE, lo.id(), BloomLevel.APPLY));
                assertEquals(BloomLevel.APPLY, added.bloomLevel());
                assertEquals(lo.id(), added.learningOutcomeId());
            }
            quizQuestionService.addQuestion(defaultQuiz.id(), admin, new AddQuestionRequest(
                    QuestionType.SINGLE_CHOICE, "Official " + lo.code(), null, opts, 0,
                    BigDecimal.TEN, lo.id(), BloomLevel.UNDERSTAND));
        }

        // Question bank exposes LO + BloomLevel, and CSV round-trip preserves them
        var bankList = quizQuestionService.bank(course.id());
        assertFalse(bankList.isEmpty());
        assertTrue(bankList.stream().allMatch(b -> b.learningOutcomeId() != null && b.bloomLevel() != null));
        String csv = bankTransferService.toCsv(bankTransferService.export(course.id()));
        var parsed = bankTransferService.fromCsv(csv);
        assertEquals(bankList.size(), parsed.size());
        assertTrue(parsed.stream().allMatch(it -> it.bloomLevel() != null && it.learningOutcomeCode() != null));

        // Publish validation now passes & publish succeeds!
        mvc.perform(get("/api/admin/courses/{id}/publish-validation", course.id())
                        .header("Authorization", adminBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.canPublish").value(true));

        CourseResponse published = courseService.updateStatus(course.id(), CourseLifecycleStatus.PUBLISHED);
        assertEquals(CourseLifecycleStatus.PUBLISHED, published.lifecycleStatus());
    }

    @Test
    void batchImportReorderAndDirectProvisioningEmails() {
        UUID admin = adminId();
        Subject sub = newSubject("W2Imp");
        CourseResponse course = courseService.create(admin, new CreateCourseRequest(
                sub.getId(), "Import Course", "Desc", 20, null, null, null, null, null, null, 30));

        // Duplicate LO code inside same import skips duplicate cleanly; creates default LessonCompletionRule & AuditLog
        ImportStructureRequest req = new ImportStructureRequest(
                List.of(
                        new ImportStructureRequest.LearningOutcomeItem("LO1", "Outcome 1", null, BloomLevel.REMEMBER, 0),
                        new ImportStructureRequest.LearningOutcomeItem("lo1", "Duplicate", null, BloomLevel.APPLY, 1)
                ),
                List.of(
                        new ImportStructureRequest.ModuleItem("Module A", "Desc A", 0, List.of(
                                new ImportStructureRequest.LessonItem("Lesson A1", null, 0, true, "LO1", List.of(
                                        new ImportStructureRequest.ContentItem(ContentType.TEXT, "T1", 0, "Text", null, "LO1")
                                )),
                                new ImportStructureRequest.LessonItem("Lesson A2", null, 1, false, null, List.of())
                        )),
                        new ImportStructureRequest.ModuleItem("Module B", "Desc B", 1, List.of())
                )
        );
        ImportStructureResponse imported = importService.importStructure(course.id(), admin, req);
        assertEquals(1, imported.createdOutcomes());
        assertEquals(1, imported.skippedDuplicates());
        assertEquals(2, imported.createdModules());
        assertEquals(2, imported.createdLessons());
        assertEquals(1, imported.createdContents());

        var mods = moduleService.list(course.id());
        var lns = lessonService.list(mods.get(0).id());
        assertEquals("LO1", lns.get(0).learningOutcomeCode());
        assertTrue(completionRules.findByLesson_Id(lns.get(0).id()).isPresent());
        assertTrue(completionRules.findByLesson_Id(lns.get(1).id()).isPresent());
        assertTrue(auditLogs.findAll().stream().anyMatch(a -> "IMPORT_COURSE_STRUCTURE".equals(a.getAction())));

        // Reorder modules & lessons
        var reorderedMods = moduleService.reorder(course.id(), List.of(mods.get(1).id(), mods.get(0).id()));
        assertEquals("Module B", reorderedMods.get(0).title());
        var reorderedLessons = lessonService.reorder(mods.get(0).id(), List.of(lns.get(1).id(), lns.get(0).id()));
        assertEquals("Lesson A2", reorderedLessons.get(0).title());

        // Cap check (>100 modules rejected)
        var tooManyMods = java.util.stream.IntStream.range(0, 101)
                .mapToObj(i -> new ImportStructureRequest.ModuleItem("M" + i, null, i, List.of()))
                .toList();
        assertThrows(BusinessException.class, () -> importService.importStructure(
                course.id(), admin, new ImportStructureRequest(null, tooManyMods)));

        // Direct provisioning email in AdminUserService & BulkEnrollRowService + emailVerifiedAt + accessExpiresAt
        var stu = adminUserService.createStudent(new CreateStudentRequest("prov-" + UUID.randomUUID() + "@oep.local", "Prov Stu"));
        assertTrue(outboxEvents.findAll().stream()
                .anyMatch(ev -> com.oep.coremodel.constant.MessagingConstants.RK_EMAIL.equals(ev.getEventType())
                        && ev.getPayload().contains("ACCOUNT_PROVISIONED")
                        && ev.getPayload().contains("account_provisioned:" + stu.userId())
                        && ev.getPayload().contains("/login")));

        CourseInviteCode code = new CourseInviteCode();
        code.setCourse(courses.getReferenceById(course.id()));
        code.setCode("BLK-" + UUID.randomUUID().toString().substring(0, 6));
        code.setCreatedBy(users.getReferenceById(admin));
        code = inviteCodes.save(code);

        String bulkEmail = "bulk-" + UUID.randomUUID() + "@oep.local";
        BulkEnrollRowResult rowRes = bulkEnrollRowService.processRow(course.id(), code.getId(), bulkEmail);
        assertEquals("CREATED_AND_ENROLLED", rowRes.status());
        assertNotNull(rowRes.temporaryPassword());
        User bulkUser = users.findByEmailIgnoreCase(bulkEmail).orElseThrow();
        assertNotNull(bulkUser.getEmailVerifiedAt());
        var enr = enrollments.findByCourseIdAndStudentId(course.id(), bulkUser.getId()).orElseThrow();
        assertNotNull(enr.getAccessExpiresAt());
        assertTrue(outboxEvents.findAll().stream()
                .anyMatch(ev -> com.oep.coremodel.constant.MessagingConstants.RK_EMAIL.equals(ev.getEventType())
                        && ev.getPayload().contains("account_provisioned:" + bulkUser.getId())));
    }

    @Test
    void safeFileReplaceHlsPrefixCleanupAndAdminPreviewUrl() throws Exception {
        UUID admin = adminId();
        Subject sub = newSubject("W2Media");
        CourseResponse course = courseService.create(admin, new CreateCourseRequest(
                sub.getId(), "Media Course", null, null, null, null, null, null, null, null, null));
        var mod = moduleService.create(course.id(), new CreateModuleRequest("M1", null, 0));
        var lesson = lessonService.create(mod.id(), new CreateLessonRequest("L1", null, 0, true));
        var video = contentService.create(lesson.id(), admin, new CreateLessonContentRequest(
                ContentType.VIDEO, "Lecture Video", 0, null, null));

        PresignedPutObjectRequest putPresigned = mock(PresignedPutObjectRequest.class);
        when(putPresigned.url()).thenReturn(URI.create("http://localhost:9000/put-url").toURL());
        when(s3Presigner.presignPutObject(any(PutObjectPresignRequest.class))).thenReturn(putPresigned);

        PresignedGetObjectRequest getPresigned = mock(PresignedGetObjectRequest.class);
        when(getPresigned.url()).thenReturn(URI.create("http://localhost:9000/get-url").toURL());
        when(s3Presigner.presignGetObject(any(GetObjectPresignRequest.class))).thenReturn(getPresigned);

        // Initial upload
        UploadUrlResponse up1 = contentService.requestUploadUrl(video.id(), new RequestUploadUrlRequest("v1.mp4", "video/mp4", 1024L));
        when(s3Client.headObject(any(HeadObjectRequest.class))).thenReturn(
                HeadObjectResponse.builder().contentLength(1024L).contentType("video/mp4").build());
        contentService.completeUpload(video.id(), new CompleteUploadRequest(1024L, 60));

        // Simulate worker having transcoded v1 into hlsPrefix
        var entity = lessonContents.findById(video.id()).orElseThrow();
        entity.setTranscodeStatus(TranscodeStatus.READY);
        entity.setHlsPrefix("hls/" + video.id() + "/old-hls-uuid");
        lessonContents.saveAndFlush(entity);

        // Admin inline preview URL returns viewUrl, hlsUrl, watermarkText
        mvc.perform(get("/api/admin/lesson-contents/{contentId}/preview-url", video.id())
                        .header("Authorization", adminBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.viewUrl").value("http://localhost:9000/get-url"))
                .andExpect(jsonPath("$.hlsUrl").value("/api/lesson-contents/" + video.id() + "/hls/master.m3u8"))
                .andExpect(jsonPath("$.watermarkText").isNotEmpty());

        // Replacement requestUploadUrl keeps old objectKey, hlsPrefix, and AVAILABLE status intact!
        UploadUrlResponse up2 = contentService.requestUploadUrl(video.id(), new RequestUploadUrlRequest("v2.mp4", "video/mp4", 2048L));
        assertNotEquals(up1.objectKey(), up2.objectKey());
        var afterAbandonedGrant = lessonContents.findById(video.id()).orElseThrow();
        assertEquals(up1.objectKey(), afterAbandonedGrant.getObjectKey());
        assertEquals("hls/" + video.id() + "/old-hls-uuid", afterAbandonedGrant.getHlsPrefix());
        assertEquals(UploadStatus.AVAILABLE, afterAbandonedGrant.getUploadStatus());
        verify(s3Client, never()).deleteObject(any(DeleteObjectRequest.class));
        verify(s3Client, never()).deleteObjects(any(DeleteObjectsRequest.class));

        // Complete replacement upload -> commits v2 and deletes old objectKey + old hlsPrefix post-commit
        when(s3Client.headObject(any(HeadObjectRequest.class))).thenReturn(
                HeadObjectResponse.builder().contentLength(2048L).contentType("video/mp4").build());
        when(s3Client.listObjectsV2(any(ListObjectsV2Request.class))).thenReturn(
                ListObjectsV2Response.builder()
                        .contents(S3Object.builder().key("hls/" + video.id() + "/old-hls-uuid/master.m3u8").build())
                        .isTruncated(false)
                        .build());

        contentService.completeUpload(video.id(), new CompleteUploadRequest(2048L, 120));
        var afterComplete = lessonContents.findById(video.id()).orElseThrow();
        assertEquals(up2.objectKey(), afterComplete.getObjectKey());
        assertNull(afterComplete.getHlsPrefix());
        verify(s3Client).deleteObject(argThat((DeleteObjectRequest r) -> up1.objectKey().equals(r.key())));
        verify(s3Client).deleteObjects(any(DeleteObjectsRequest.class));

        // StorageService.deletePrefix rejects non-hls/ prefix
        assertThrows(IllegalArgumentException.class, () -> storageService.deletePrefix("lesson-contents/abc"));
        assertThrows(IllegalArgumentException.class, () -> storageService.deletePrefix(null));
    }
}
