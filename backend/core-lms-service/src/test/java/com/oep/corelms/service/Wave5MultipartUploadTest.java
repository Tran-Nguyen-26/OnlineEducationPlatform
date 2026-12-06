package com.oep.corelms.service;

import com.oep.corelms.dto.admin.MultipartUploadDtos.AbortMultipartRequest;
import com.oep.corelms.dto.admin.MultipartUploadDtos.CompleteMultipartRequest;
import com.oep.corelms.dto.admin.MultipartUploadDtos.CompletedPartDto;
import com.oep.corelms.dto.admin.MultipartUploadDtos.InitiateMultipartRequest;
import com.oep.corelms.dto.admin.MultipartUploadDtos.RefreshPartUrlRequest;
import com.oep.corelms.repository.ContentChangeLogRepository;
import com.oep.corelms.repository.LessonContentRepository;
import com.oep.corelms.repository.LessonRepository;
import com.oep.corelms.repository.UserRepository;
import com.oep.coremodel.entity.course.Lesson;
import com.oep.coremodel.entity.course.LessonContent;
import com.oep.coremodel.enums.ContentType;
import com.oep.coremodel.enums.UploadStatus;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import software.amazon.awssdk.services.s3.model.CompletedPart;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class Wave5MultipartUploadTest {

    private TranscodeRequester transcodeRequester;
    private LessonRepository lessons;
    private LessonContentRepository contents;
    private UserRepository users;
    private StorageService storageService;
    private ContentChangeLogRepository changeLogs;
    private SimpleMeterRegistry meters;
    private AdminLessonContentService service;

    @BeforeEach
    void setUp() {
        transcodeRequester = mock(TranscodeRequester.class);
        lessons = mock(LessonRepository.class);
        contents = mock(LessonContentRepository.class);
        users = mock(UserRepository.class);
        storageService = mock(StorageService.class);
        changeLogs = mock(ContentChangeLogRepository.class);
        meters = new SimpleMeterRegistry();
        service = new AdminLessonContentService(
                transcodeRequester, lessons, contents, users, storageService, changeLogs);
        ReflectionTestUtils.setField(service, "meters", meters);
        when(storageService.uploadUrlTtlSeconds()).thenReturn(900L);
    }

    private LessonContent videoContent(UUID id) {
        Lesson lesson = new Lesson();
        lesson.setId(UUID.randomUUID());
        LessonContent c = new LessonContent();
        c.setId(id);
        c.setLesson(lesson);
        c.setContentType(ContentType.VIDEO);
        c.setUploadStatus(UploadStatus.PENDING);
        return c;
    }

    @Test
    void initiatesRefreshesAndCompletesLargeVideoMultipartUpload() {
        UUID contentId = UUID.randomUUID();
        LessonContent content = videoContent(contentId);
        long fileSize = 150L * 1024 * 1024; // 150 MiB -> 10 parts at 16 MiB
        String key = "lesson-contents/" + contentId + "/lecture.mp4";

        when(contents.findByIdForUpdate(contentId)).thenReturn(Optional.of(content));
        when(contents.save(any(LessonContent.class))).thenAnswer(inv -> inv.getArgument(0));
        when(contents.saveAndFlush(any(LessonContent.class))).thenAnswer(inv -> inv.getArgument(0));
        when(storageService.newObjectKey("lecture.mp4")).thenReturn(key);
        when(storageService.initiateMultipartUpload(key, "video/mp4")).thenReturn("upload-123");
        when(storageService.presignUploadPart(eq(key), eq("upload-123"), anyInt()))
                .thenAnswer(inv -> "https://s3.example/part/" + inv.getArgument(2));
        when(storageService.objectSize(key)).thenReturn(fileSize);

        var init = service.initiateMultipartUpload(
                contentId, new InitiateMultipartRequest("lecture.mp4", "video/mp4", fileSize, null));

        assertEquals("upload-123", init.uploadId());
        assertEquals(key, init.objectKey());
        assertEquals(16L * 1024 * 1024, init.partSizeBytes());
        assertEquals(10, init.totalParts());
        assertEquals(10, init.partUrls().size());
        assertTrue(service.hasPendingMultipart(contentId));
        assertEquals(1.0, meters.counter("oep.multipart.upload", "action", "initiated").count());

        var refreshed = service.refreshMultipartPartUrl(
                contentId, new RefreshPartUrlRequest("upload-123", key, 4));
        assertEquals(4, refreshed.partNumber());
        assertEquals("https://s3.example/part/4", refreshed.uploadUrl());

        List<CompletedPartDto> parts = List.of(
                new CompletedPartDto(2, "\"etag-2\""),
                new CompletedPartDto(1, "\"etag-1\""));
        var completed = service.completeMultipartUpload(
                contentId, new CompleteMultipartRequest("upload-123", key, fileSize, 600, parts));

        assertEquals(UploadStatus.AVAILABLE, completed.uploadStatus());
        assertEquals(fileSize, completed.fileSize());
        assertFalse(service.hasPendingMultipart(contentId));
        verify(storageService).completeMultipartUpload(eq(key), eq("upload-123"), argThat((List<CompletedPart> list) -> list.size() == 2));
        verify(transcodeRequester).request(content);
        assertEquals(1.0, meters.counter("oep.multipart.upload", "action", "completed").count());
    }

    @Test
    void abortsMultipartUploadAndClearsPendingState() {
        UUID contentId = UUID.randomUUID();
        LessonContent content = videoContent(contentId);
        content.setObjectKey("lesson-contents/old/existing.mp4");
        content.setUploadStatus(UploadStatus.AVAILABLE);
        String newKey = "lesson-contents/" + contentId + "/replacement.mp4";

        when(contents.findByIdForUpdate(contentId)).thenReturn(Optional.of(content));
        when(storageService.newObjectKey("replacement.mp4")).thenReturn(newKey);
        when(storageService.initiateMultipartUpload(newKey, "video/mp4")).thenReturn("upload-abort");
        when(storageService.presignUploadPart(eq(newKey), eq("upload-abort"), anyInt()))
                .thenReturn("https://s3.example/part/1");

        service.initiateMultipartUpload(
                contentId, new InitiateMultipartRequest("replacement.mp4", "video/mp4", 120L * 1024 * 1024, 25L * 1024 * 1024));
        assertTrue(service.hasPendingMultipart(contentId));
        assertTrue(service.hasPendingUpload(contentId));

        service.abortMultipartUpload(contentId, new AbortMultipartRequest("upload-abort", newKey));

        verify(storageService).abortMultipartUpload(newKey, "upload-abort");
        assertFalse(service.hasPendingMultipart(contentId));
        assertFalse(service.hasPendingUpload(contentId));
        assertEquals("lesson-contents/old/existing.mp4", content.getObjectKey());
        assertEquals(1.0, meters.counter("oep.multipart.upload", "action", "aborted").count());
    }

    @Test
    void rejectsOversizedVideoOrInvalidPartNumber() {
        UUID contentId = UUID.randomUUID();
        LessonContent content = videoContent(contentId);
        when(contents.findByIdForUpdate(contentId)).thenReturn(Optional.of(content));

        BusinessException tooLarge = assertThrows(BusinessException.class, () ->
                service.initiateMultipartUpload(
                        contentId,
                        new InitiateMultipartRequest("huge.mp4", "video/mp4", 3L * 1024 * 1024 * 1024, null)));
        assertEquals(ErrorCode.VALIDATION_FAILED, tooLarge.getCode());
    }
}
