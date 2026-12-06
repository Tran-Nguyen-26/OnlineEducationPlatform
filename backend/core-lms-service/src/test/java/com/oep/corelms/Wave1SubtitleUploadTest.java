package com.oep.corelms;

import com.oep.corelms.config.MinioBucketInitializer;
import com.oep.corelms.dto.admin.*;
import com.oep.corelms.repository.*;
import com.oep.corelms.service.*;
import com.oep.corelms.service.AdminLessonContentService.CompleteSubtitleRequest;
import com.oep.coremodel.entity.course.Subject;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.registration.CourseInviteCode;
import com.oep.coremodel.enums.*;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = {
        "oep.storage.endpoint=http://localhost:9000",
        "oep.storage.access-key=oep",
        "oep.storage.secret-key=oep_secret",
        "oep.storage.bucket=oep-content",
        "spring.rabbitmq.listener.simple.auto-startup=false"
})
@Testcontainers(disabledWithoutDocker = true)
class Wave1SubtitleUploadTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.14");

    @MockBean private MinioBucketInitializer minioBucketInitializer;
    @MockBean private StorageService storageService;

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

    @Autowired UserRepository users;
    @Autowired AdminUserService adminUserService;
    @Autowired AdminCourseService courseService;
    @Autowired AdminModuleService moduleService;
    @Autowired AdminLessonService lessonService;
    @Autowired AdminLessonContentService contentService;
    @Autowired StudentCourseContentService studentContentService;
    @Autowired LessonContentRepository lessonContents;
    @Autowired SubjectRepository subjects;
    @Autowired CourseRepository courses;
    @Autowired CourseInviteCodeRepository inviteCodes;
    @Autowired EnrollmentRepository enrollments;

    @Test
    void validatesAndDeletesOversizedSubtitleConvertsSrtAndExposesViewUrl() {
        var root = users.findAll().stream().filter(u -> u.isRootAdmin()).findFirst().orElseThrow();
        var stu = adminUserService.createStudent(new CreateStudentRequest("sub-" + UUID.randomUUID() + "@oep.local", "Sub Stu"));

        Subject sub = new Subject(); sub.setName("VttSub-" + UUID.randomUUID()); sub = subjects.save(sub);
        var c = courseService.create(root.getId(), new CreateCourseRequest(
                sub.getId(), "Video Sub Course", "D", null, null, null, LearningMode.FREE_NAVIGATION, BigDecimal.ZERO, 50, 70));
        var m = moduleService.create(c.id(), new CreateModuleRequest("M1", "D", 0));
        var l = lessonService.create(m.id(), new CreateLessonRequest("L1", "D", 0, true));
        var video = contentService.create(l.id(), root.getId(), new CreateLessonContentRequest(ContentType.VIDEO, "Video 1", 0, null, null));

        // Prepare video as AVAILABLE before publishing (Layer 1 publish validation requires >=1 AVAILABLE content)
        var entity = lessonContents.findById(video.id()).orElseThrow();
        entity.setObjectKey("lesson-contents/" + video.id() + "/video.mp4");
        entity.setUploadStatus(UploadStatus.AVAILABLE);
        lessonContents.save(entity);
        courseService.updateStatus(c.id(), CourseLifecycleStatus.PUBLISHED);

        var courseEntity = courses.getReferenceById(c.id());
        var ic = new CourseInviteCode(); ic.setCourse(courseEntity); ic.setCode("VTT-" + UUID.randomUUID().toString().substring(0, 6)); ic.setCreatedBy(root);
        ic = inviteCodes.save(ic);
        Enrollment en = new Enrollment(); en.setCourse(courseEntity); en.setStudent(users.getReferenceById(stu.userId())); en.setInviteCode(ic); en.setStatus(EnrollmentStatus.ACTIVE);
        enrollments.save(en);

        when(storageService.newSubtitleKey(eq(video.id()), anyString()))
                .thenAnswer(inv -> "subtitles/" + video.id() + "/" + UUID.randomUUID() + "/" + inv.getArgument(1));
        when(storageService.presignUpload(anyString(), anyString())).thenReturn("http://minio/put-sub");
        when(storageService.presignView(anyString())).thenAnswer(inv -> "http://minio/get/" + inv.getArgument(0));
        when(storageService.viewUrlTtlSeconds()).thenReturn(600L);

        // 1. Oversized (> 5 MB) in headObject -> deleted immediately and rejected
        var bigKey = "subtitles/" + video.id() + "/big/sub.vtt";
        when(storageService.inspectObject(bigKey)).thenReturn(new StorageService.StoredObjectInfo(6L * 1024 * 1024, "text/vtt"));
        var tooBig = assertThrows(BusinessException.class, () -> contentService.completeSubtitleUpload(
                video.id(), new CompleteSubtitleRequest(bigKey, "big.vtt", 6L * 1024 * 1024)));
        assertEquals(ErrorCode.VALIDATION_FAILED, tooBig.getCode());
        verify(storageService).deleteObject(bigKey);

        // 2. Valid .srt converted to .vtt and exposed in ViewUrlResponse with watermarkText
        var srtUp = contentService.requestSubtitleUploadUrl(video.id(), new RequestUploadUrlRequest("lecture.srt", "text/plain", 128L));
        when(storageService.inspectObject(srtUp.objectKey())).thenReturn(new StorageService.StoredObjectInfo(128L, "text/plain"));
        when(storageService.readText(srtUp.objectKey())).thenReturn("1\n00:00:01,000 --> 00:00:03,500\nXin chào các bạn");

        var updated = contentService.completeSubtitleUpload(video.id(), new CompleteSubtitleRequest(srtUp.objectKey(), "lecture.srt", 128L));
        assertEquals("lecture.srt", updated.vttFileName());
        verify(storageService).putText(contains(".vtt"), eq("text/vtt"), argThat(txt -> txt.startsWith("WEBVTT") && txt.contains("00:00:01.000 --> 00:00:03.500")));

        var view = studentContentService.getContentViewUrl(video.id(), stu.userId(), "STUDENT");
        assertNotNull(view.subtitleUrl());
        assertNotNull(view.watermarkText());
        assertTrue(view.watermarkText().contains(stu.userId().toString().substring(0, 8).toUpperCase()));

        // 3. Delete subtitle clears vttFileName and deletes object after commit
        var cleared = contentService.deleteSubtitle(video.id());
        assertNull(cleared.vttFileName());
        verify(storageService, atLeastOnce()).deleteObject(contains(".vtt"));
    }
}
