package com.oep.corelms.service;

import com.oep.corelms.repository.LessonContentRepository;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.course.CourseModule;
import com.oep.coremodel.entity.course.Lesson;
import com.oep.coremodel.entity.course.LessonContent;
import com.oep.coremodel.enums.CourseLifecycleStatus;
import com.oep.coremodel.enums.ContentType;
import com.oep.coremodel.enums.UploadStatus;
import com.oep.coremodel.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StudentSubtitleTest {
    private final UUID contentId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private LessonContent content;
    private StorageService storage;
    private StudentCourseContentService service;

    @BeforeEach
    void setUp() {
        Course course = new Course();
        course.setId(UUID.randomUUID());
        course.setLifecycleStatus(CourseLifecycleStatus.DRAFT);
        CourseModule module = new CourseModule();
        module.setCourse(course);
        Lesson lesson = new Lesson();
        lesson.setModule(module);
        content = new LessonContent();
        content.setLesson(lesson);
        content.setFileName("lesson.vtt");
        content.setContentType(ContentType.FILE);
        content.setObjectKey("lesson-contents/lesson.vtt");
        content.setUploadStatus(UploadStatus.AVAILABLE);

        LessonContentRepository contents = mock(LessonContentRepository.class);
        when(contents.findById(contentId)).thenReturn(Optional.of(content));
        storage = mock(StorageService.class);
        service = mock(StudentCourseContentService.class, CALLS_REAL_METHODS);
        ReflectionTestUtils.setField(service, "lessonContents", contents);
        ReflectionTestUtils.setField(service, "storageService", storage);
    }

    @Test
    void servesAuthorizedSmallVtt() {
        when(storage.objectSize(content.getObjectKey())).thenReturn(42L);
        when(storage.readText(content.getObjectKey())).thenReturn("WEBVTT\n\n00:00:01.000 --> 00:00:02.000\nHello");
        assertEquals("WEBVTT\n\n00:00:01.000 --> 00:00:02.000\nHello",
                service.getSubtitleVtt(contentId, userId, "ADMIN"));
    }

    @Test
    void rejectsUnpublishedCourseBeforeReadingFile() {
        assertThrows(BusinessException.class, () -> service.getSubtitleVtt(contentId, userId, "STUDENT"));
        verify(storage, never()).readText(content.getObjectKey());
    }

    @Test
    void rejectsOversizedOrInvalidTrack() {
        when(storage.objectSize(content.getObjectKey())).thenReturn(5L * 1024 * 1024 + 1);
        assertThrows(BusinessException.class, () -> service.getSubtitleVtt(contentId, userId, "ADMIN"));
        verify(storage, never()).readText(content.getObjectKey());
        when(storage.objectSize(content.getObjectKey())).thenReturn(20L);
        when(storage.readText(content.getObjectKey())).thenReturn("not a subtitle");
        assertThrows(BusinessException.class, () -> service.getSubtitleVtt(contentId, userId, "ADMIN"));
        when(storage.readText(content.getObjectKey())).thenReturn("WEBVTTBAD\n\n00:00:01.000 --> 00:00:02.000\nHello");
        assertThrows(BusinessException.class, () -> service.getSubtitleVtt(contentId, userId, "ADMIN"));
    }
}
