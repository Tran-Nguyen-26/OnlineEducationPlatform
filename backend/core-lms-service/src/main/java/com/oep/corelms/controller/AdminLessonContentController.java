package com.oep.corelms.controller;

import com.oep.corelms.dto.admin.CompleteUploadRequest;
import com.oep.corelms.dto.admin.CreateLessonContentRequest;
import com.oep.corelms.dto.admin.LessonContentResponse;
import com.oep.corelms.dto.admin.MultipartUploadDtos.AbortMultipartRequest;
import com.oep.corelms.dto.admin.MultipartUploadDtos.CompleteMultipartRequest;
import com.oep.corelms.dto.admin.MultipartUploadDtos.InitiateMultipartRequest;
import com.oep.corelms.dto.admin.MultipartUploadDtos.InitiateMultipartResponse;
import com.oep.corelms.dto.admin.MultipartUploadDtos.PartUploadUrl;
import com.oep.corelms.dto.admin.MultipartUploadDtos.RefreshPartUrlRequest;
import com.oep.corelms.dto.admin.ReorderRequest;
import com.oep.corelms.dto.admin.RequestUploadUrlRequest;
import com.oep.corelms.dto.admin.UpdateLessonContentRequest;
import com.oep.corelms.dto.admin.UploadUrlResponse;
import com.oep.corelms.dto.student.ViewUrlResponse;
import com.oep.corelms.service.AdminLessonContentService;
import com.oep.corelms.service.AiTutorContentDeletionService;
import com.oep.corelms.service.AiTutorContentUpdateService;
import com.oep.corelms.service.AiTutorFileReplacementService;
import com.oep.corelms.service.AuditLogService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class AdminLessonContentController {

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private AiTutorContentDeletionService aiTutorDeletion;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private AiTutorContentUpdateService aiTutorUpdate;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private AiTutorFileReplacementService aiTutorFiles;

    private final AdminLessonContentService contentService;
    private final AuditLogService auditLogService;
    private final com.oep.corelms.service.ContentChangeLogService changeLog;

    @PostMapping("/api/admin/lessons/{lessonId}/contents")
    @org.springframework.transaction.annotation.Transactional
    public LessonContentResponse create(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID lessonId,
                                         @Valid @RequestBody CreateLessonContentRequest request) {
        UUID adminId = UUID.fromString(jwt.getSubject());
        LessonContentResponse response = contentService.create(lessonId, adminId, request);
        changeLog.record(response.id(), adminId, "CREATED");
        auditLogService.record(adminId, "CREATE_LESSON_CONTENT", "LESSON_CONTENT", response.id(),
                Map.of("lessonId", lessonId.toString(), "contentType", response.contentType().name()));
        return response;
    }

    @GetMapping("/api/admin/lessons/{lessonId}/contents")
    public List<LessonContentResponse> list(@PathVariable UUID lessonId) {
        return contentService.list(lessonId);
    }

    @PatchMapping("/api/admin/lessons/{lessonId}/contents/reorder")
    @org.springframework.transaction.annotation.Transactional
    public List<LessonContentResponse> reorder(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID lessonId,
                                               @Valid @RequestBody ReorderRequest request) {
        List<LessonContentResponse> response = contentService.reorder(lessonId, request.orderedIds());
        auditLogService.record(UUID.fromString(jwt.getSubject()), "REORDER_LESSON_CONTENTS", "LESSON", lessonId,
                Map.of("count", response.size()));
        return response;
    }

    @GetMapping("/api/admin/lesson-contents/{contentId}/preview-url")
    public ViewUrlResponse previewUrl(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID contentId) {
        return contentService.previewUrl(contentId, UUID.fromString(jwt.getSubject()));
    }

    @PatchMapping("/api/admin/lesson-contents/{contentId}")
    @org.springframework.transaction.annotation.Transactional
    public LessonContentResponse update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID contentId,
                                         @Valid @RequestBody UpdateLessonContentRequest request) {
        UUID adminId = UUID.fromString(jwt.getSubject());
        LessonContentResponse response;
        if (aiTutorUpdate == null) {
            response = contentService.update(contentId, request);
            changeLog.record(contentId, adminId, "UPDATED");
        } else {
            response = aiTutorUpdate.update(contentId, request, adminId);
        }
        auditLogService.record(UUID.fromString(jwt.getSubject()), "UPDATE_LESSON_CONTENT", "LESSON_CONTENT", contentId, null);
        return response;
    }

    @PostMapping("/api/admin/lesson-contents/{contentId}/transcode")
    @org.springframework.transaction.annotation.Transactional
    public LessonContentResponse retranscode(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID contentId) {
        LessonContentResponse r = contentService.retranscode(contentId);
        auditLogService.record(UUID.fromString(jwt.getSubject()), "RETRANSCODE_VIDEO", "LESSON_CONTENT", contentId, null);
        return r;
    }

    @DeleteMapping("/api/admin/lesson-contents/{contentId}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID contentId) {
        if (aiTutorDeletion == null) contentService.delete(contentId);
        else aiTutorDeletion.delete(contentId);
        auditLogService.recordIndependent(UUID.fromString(jwt.getSubject()), "DELETE_LESSON_CONTENT", "LESSON_CONTENT", contentId, null);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/api/admin/lesson-contents/{contentId}/upload-url")
    public UploadUrlResponse requestUploadUrl(@PathVariable UUID contentId, @Valid @RequestBody RequestUploadUrlRequest request) {
        return aiTutorFiles == null
                ? contentService.requestUploadUrl(contentId, request)
                : aiTutorFiles.requestUploadUrl(contentId, request);
    }

    @PostMapping("/api/admin/lesson-contents/{contentId}/complete-upload")
    public LessonContentResponse completeUpload(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID contentId, @Valid @RequestBody CompleteUploadRequest request) {
        if (aiTutorFiles != null) {
            return aiTutorFiles.completeUpload(contentId, request, UUID.fromString(jwt.getSubject()));
        }
        LessonContentResponse response = contentService.completeUpload(contentId, request);
        changeLog.record(contentId, UUID.fromString(jwt.getSubject()), "FILE_REPLACED");
        return response;
    }

    @PostMapping("/api/admin/lesson-contents/{contentId}/multipart/initiate")
    public InitiateMultipartResponse initiateMultipart(@PathVariable UUID contentId,
                                                       @Valid @RequestBody InitiateMultipartRequest request) {
        return contentService.initiateMultipartUpload(contentId, request);
    }

    @PostMapping("/api/admin/lesson-contents/{contentId}/multipart/part-url")
    public PartUploadUrl refreshMultipartPartUrl(@PathVariable UUID contentId,
                                                 @Valid @RequestBody RefreshPartUrlRequest request) {
        return contentService.refreshMultipartPartUrl(contentId, request);
    }

    @PostMapping("/api/admin/lesson-contents/{contentId}/multipart/complete")
    @org.springframework.transaction.annotation.Transactional
    public LessonContentResponse completeMultipart(@AuthenticationPrincipal Jwt jwt,
                                                   @PathVariable UUID contentId,
                                                   @Valid @RequestBody CompleteMultipartRequest request) {
        UUID adminId = UUID.fromString(jwt.getSubject());
        LessonContentResponse response = contentService.completeMultipartUpload(contentId, request);
        changeLog.record(contentId, adminId, "FILE_REPLACED");
        auditLogService.record(adminId, "MULTIPART_UPLOAD_COMPLETE", "LESSON_CONTENT", contentId,
                Map.of("fileSize", request.fileSize(), "parts", request.parts().size()));
        return response;
    }

    @PostMapping("/api/admin/lesson-contents/{contentId}/multipart/abort")
    public ResponseEntity<Void> abortMultipart(@PathVariable UUID contentId,
                                               @Valid @RequestBody AbortMultipartRequest request) {
        contentService.abortMultipartUpload(contentId, request);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/api/admin/lesson-contents/{contentId}/history")
    public List<com.oep.corelms.service.ContentChangeLogService.Entry> history(@PathVariable UUID contentId) {
        return changeLog.history(contentId);
    }

    @PostMapping("/api/admin/lesson-contents/{contentId}/subtitle/upload-url")
    @org.springframework.transaction.annotation.Transactional
    public UploadUrlResponse requestSubtitleUploadUrl(@PathVariable UUID contentId,
                                                      @Valid @RequestBody RequestUploadUrlRequest request) {
        return contentService.requestSubtitleUploadUrl(contentId, request);
    }

    @PostMapping("/api/admin/lesson-contents/{contentId}/subtitle/complete-upload")
    @org.springframework.transaction.annotation.Transactional
    public LessonContentResponse completeSubtitleUpload(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID contentId,
            @Valid @RequestBody AdminLessonContentService.CompleteSubtitleRequest request) {
        UUID adminId = UUID.fromString(jwt.getSubject());
        LessonContentResponse response = contentService.completeSubtitleUpload(contentId, request);
        changeLog.recordCurrentVersion(contentId, adminId, "SUBTITLE_UPDATED");
        auditLogService.record(adminId, "UPLOAD_SUBTITLE", "LESSON_CONTENT", contentId,
                Map.of("fileName", response.vttFileName() == null ? "" : response.vttFileName()));
        return response;
    }

    @DeleteMapping("/api/admin/lesson-contents/{contentId}/subtitle")
    @org.springframework.transaction.annotation.Transactional
    public LessonContentResponse deleteSubtitle(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID contentId) {
        UUID adminId = UUID.fromString(jwt.getSubject());
        LessonContentResponse response = contentService.deleteSubtitle(contentId);
        changeLog.recordCurrentVersion(contentId, adminId, "SUBTITLE_DELETED");
        auditLogService.record(adminId, "DELETE_SUBTITLE", "LESSON_CONTENT", contentId, Map.of());
        return response;
    }
}
