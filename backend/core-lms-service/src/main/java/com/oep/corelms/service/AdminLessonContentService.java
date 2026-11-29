package com.oep.corelms.service;

import com.oep.corelms.dto.admin.CompleteUploadRequest;
import com.oep.corelms.dto.admin.CreateLessonContentRequest;
import com.oep.corelms.dto.admin.LessonContentResponse;
import com.oep.corelms.dto.admin.RequestUploadUrlRequest;
import com.oep.corelms.dto.admin.UpdateLessonContentRequest;
import com.oep.corelms.dto.admin.UploadUrlResponse;
import com.oep.corelms.repository.LessonContentRepository;
import com.oep.corelms.repository.LessonRepository;
import com.oep.corelms.repository.UserRepository;
import com.oep.coremodel.entity.course.Lesson;
import com.oep.coremodel.entity.course.LessonContent;
import com.oep.coremodel.enums.ContentType;
import com.oep.coremodel.enums.UploadStatus;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Video/tài liệu go through requestUploadUrl -> browser PUTs to MinIO -> completeUpload; TEXT/LINK are set directly. */
@Service
@RequiredArgsConstructor
public class AdminLessonContentService {

    private static final Set<ContentType> FILE_BASED_TYPES =
            EnumSet.of(ContentType.VIDEO, ContentType.PDF, ContentType.SLIDE, ContentType.DOCUMENT, ContentType.FILE);

    static boolean isFileBasedType(ContentType type) {
        return FILE_BASED_TYPES.contains(type);
    }

    private final TranscodeRequester transcodeRequester;
    private final LessonRepository lessons;
    private final LessonContentRepository contents;
    private final UserRepository users;
    private final StorageService storageService;
    private final com.oep.corelms.repository.ContentChangeLogRepository changeLogs;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private AiTutorIndexOutbox aiIndexOutbox;

    @Value("${oep.storage.upload-url-ttl-seconds:900}")
    private long uploadUrlTtlSeconds;

    @Transactional
    public LessonContentResponse create(UUID lessonId, UUID adminId, CreateLessonContentRequest request) {
        Lesson lesson = lessons.findById(lessonId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Lesson not found"));

        LessonContent content = new LessonContent();
        content.setLesson(lesson);
        content.setContentType(request.contentType());
        content.setTitle(request.title());
        content.setPosition(request.position());
        content.setCreatedBy(users.getReferenceById(adminId));

        if (FILE_BASED_TYPES.contains(request.contentType())) {
            content.setUploadStatus(UploadStatus.PENDING);
        } else if (request.contentType() == ContentType.TEXT) {
            if (request.textContent() == null || request.textContent().isBlank()) {
                throw new BusinessException(ErrorCode.VALIDATION_FAILED, "textContent is required for TEXT content");
            }
            content.setTextContent(request.textContent());
            content.setUploadStatus(UploadStatus.AVAILABLE);
        } else if (request.contentType() == ContentType.LINK) {
            if (request.externalUrl() == null || request.externalUrl().isBlank()) {
                throw new BusinessException(ErrorCode.VALIDATION_FAILED, "externalUrl is required for LINK content");
            }
            content.setExternalUrl(request.externalUrl());
            content.setUploadStatus(UploadStatus.AVAILABLE);
        }

        content = contents.saveAndFlush(content);
        if (aiIndexOutbox != null) aiIndexOutbox.publishIfEligible(content);
        return LessonContentResponse.from(content);
    }

    @Transactional(readOnly = true)
    public List<LessonContentResponse> list(UUID lessonId) {
        return contents.findByLesson_IdOrderByPositionAsc(lessonId).stream().map(LessonContentResponse::from).toList();
    }

    @Transactional
    public LessonContentResponse update(UUID contentId, UpdateLessonContentRequest request) {
        LessonContent content = findOrThrow(contentId);
        requireNotDeleting(content);
        content.setTitle(request.title());
        content.setPosition(request.position());
        if (content.getContentType() == ContentType.TEXT) {
            content.setTextContent(request.textContent());
        } else if (content.getContentType() == ContentType.LINK) {
            content.setExternalUrl(request.externalUrl());
        }
        return LessonContentResponse.from(contents.saveAndFlush(content));
    }

    @Transactional
    public void delete(UUID contentId) {
        LessonContent content = findOrThrow(contentId);
        String objectKey = content.getObjectKey();
        String vttKey = content.getVttStorageKey();
        changeLogs.deleteByContent_Id(contentId);
        contents.deleteById(contentId);
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            if (objectKey != null && !objectKey.isBlank()) storageService.deleteObject(objectKey);
                            if (vttKey != null && !vttKey.isBlank()) storageService.deleteObject(vttKey);
                        }
                    });
        }
    }

    @Transactional
    public UploadUrlResponse requestUploadUrl(UUID contentId, RequestUploadUrlRequest request) {
        LessonContent content = findOrThrow(contentId);
        requireNotDeleting(content);
        if (!FILE_BASED_TYPES.contains(content.getContentType())) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "This content type does not take a file upload");
        }

        AiTutorLearningFilePolicy.maximumBytes(content.getContentType(), request.fileName(), request.mimeType());
        if (request.fileSize() != null) {
            requireWithinLimit(content.getContentType(), request.fileName(), request.fileSize());
        }
        String objectKey = storageService.newObjectKey(request.fileName());
        content.setObjectKey(objectKey);
        content.setFileName(request.fileName());
        content.setMimeType(request.mimeType());
        content.setUploadStatus(UploadStatus.PENDING);
        contents.save(content);

        String uploadUrl = storageService.presignUpload(objectKey, request.mimeType());
        return new UploadUrlResponse(uploadUrl, objectKey, uploadUrlTtlSeconds);
    }

    @Transactional
    public LessonContentResponse completeUpload(UUID contentId, CompleteUploadRequest request) {
        LessonContent content = findOrThrow(contentId);
        requireNotDeleting(content);
        boolean initialUpload = content.getFileSize() == null;
        if (content.getObjectKey() == null) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "No upload was requested for this content");
        }
        long maximumBytes = AiTutorLearningFilePolicy.maximumBytes(
                content.getContentType(), content.getFileName(), content.getMimeType());
        long size;
        if (maximumBytes > 0) {
            StorageService.StoredObjectInfo stored;
            try {
                stored = storageService.inspectObject(content.getObjectKey());
            } catch (RuntimeException e) {
                throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Uploaded file could not be found in storage");
            }
            if (stored.sizeBytes() != request.fileSize()
                    || !AiTutorLearningFilePolicy.baseMime(stored.mimeType()).equals(
                    AiTutorLearningFilePolicy.baseMime(content.getMimeType()))) {
                storageService.deleteObject(content.getObjectKey());
                throw new BusinessException(ErrorCode.VALIDATION_FAILED,
                        "Uploaded file size or MIME type does not match the confirmed learning content");
            }
            if (stored.sizeBytes() > maximumBytes) {
                storageService.deleteObject(content.getObjectKey());
                throw new BusinessException(ErrorCode.VALIDATION_FAILED,
                        "Learning content exceeds the allowed upload size");
            }
            size = stored.sizeBytes();
        } else {
            Long actual = storageService.objectSize(content.getObjectKey());
            if (actual == null || actual <= 0) {
                throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Uploaded file could not be found in storage");
            }
            size = actual;
        }
        try {
            requireWithinLimit(content.getContentType(), content.getFileName(), size);
        } catch (BusinessException tooLarge) {
            storageService.deleteObject(content.getObjectKey());
            throw tooLarge;
        }
        content.setFileSize(size);
        content.setDurationSeconds(request.durationSeconds());
        content.setUploadStatus(UploadStatus.AVAILABLE);
        transcodeRequester.request(content);   // VIDEO only: adaptive HLS version is prepared in the background
        content = contents.saveAndFlush(content);
        if (initialUpload && aiIndexOutbox != null) aiIndexOutbox.publishIfEligible(content);
        return LessonContentResponse.from(content);
    }

    /** Re-runs HLS preparation (e.g. after a FAILED transcode). */
    @Transactional
    public LessonContentResponse retranscode(UUID contentId) {
        LessonContent content = findOrThrow(contentId);
        requireNotDeleting(content);
        if (content.getUploadStatus() != UploadStatus.AVAILABLE) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Video must be uploaded and AVAILABLE before transcoding");
        }
        if (!transcodeRequester.request(content)) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Only uploaded videos can be transcoded");
        }
        return LessonContentResponse.from(contents.saveAndFlush(content));
    }

    public record CompleteSubtitleRequest(
            @jakarta.validation.constraints.NotBlank String objectKey,
            @jakarta.validation.constraints.NotBlank String fileName,
            @jakarta.validation.constraints.Positive long fileSize) {}

    @Transactional
    public UploadUrlResponse requestSubtitleUploadUrl(UUID contentId, RequestUploadUrlRequest request) {
        LessonContent content = findOrThrow(contentId);
        requireNotDeleting(content);
        if (content.getContentType() != ContentType.VIDEO) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Chỉ bài học loại Video mới hỗ trợ phụ đề .vtt/.srt");
        }
        String name = request.fileName() == null ? "" : request.fileName().trim().toLowerCase(java.util.Locale.ROOT);
        if (!name.endsWith(".vtt") && !name.endsWith(".srt")) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Định dạng phụ đề không hợp lệ (chỉ chấp nhận .vtt hoặc .srt)");
        }
        if (request.fileSize() != null && request.fileSize() > MAX_SUBTITLE_BYTES) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Tệp quá lớn: phụ đề (.vtt/.srt) tối đa 5 MB");
        }
        String key = storageService.newSubtitleKey(contentId, request.fileName());
        String uploadMime = (request.mimeType() == null || request.mimeType().isBlank()) ? "text/vtt" : request.mimeType();
        String uploadUrl = storageService.presignUpload(key, uploadMime);
        return new UploadUrlResponse(uploadUrl, key, uploadUrlTtlSeconds);
    }

    @Transactional
    public LessonContentResponse completeSubtitleUpload(UUID contentId, CompleteSubtitleRequest request) {
        LessonContent content = findOrThrow(contentId);
        requireNotDeleting(content);
        if (content.getContentType() != ContentType.VIDEO) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Chỉ bài học loại Video mới hỗ trợ phụ đề .vtt/.srt");
        }
        String key = request.objectKey().trim();
        if (!key.startsWith("subtitles/" + contentId + "/")) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Object key phụ đề không thuộc nội dung này");
        }

        StorageService.StoredObjectInfo stored;
        try {
            stored = storageService.inspectObject(key);
        } catch (RuntimeException e) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Không tìm thấy tệp phụ đề vừa tải lên trên bộ nhớ");
        }
        if (stored.sizeBytes() <= 0 || stored.sizeBytes() > MAX_SUBTITLE_BYTES) {
            storageService.deleteObject(key);
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Tệp phụ đề vượt quá giới hạn 5 MB hoặc rỗng");
        }

        String rawText;
        try {
            rawText = storageService.readText(key);
        } catch (RuntimeException e) {
            storageService.deleteObject(key);
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Không thể đọc nội dung tệp phụ đề");
        }

        String lowerName = request.fileName().trim().toLowerCase(java.util.Locale.ROOT);
        if (rawText == null || !rawText.contains("-->")) {
            storageService.deleteObject(key);
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Nội dung phụ đề không đúng định dạng WebVTT/SRT");
        }

        String finalKey = key;
        String finalFileName = request.fileName().trim();
        String oldVttKey = content.getVttStorageKey();

        if (lowerName.endsWith(".srt") || !rawText.stripLeading().startsWith("WEBVTT")) {
            String normalized = convertSrtToWebVtt(rawText);
            finalKey = storageService.newSubtitleKey(contentId, finalFileName.replaceAll("\\.(srt|vtt)$", "") + ".vtt");
            storageService.putText(finalKey, "text/vtt", normalized);
            final String uploadedRawKey = key;
            registerAfterCommitDelete(uploadedRawKey);
        }

        if (oldVttKey != null && !oldVttKey.isBlank() && !oldVttKey.equals(finalKey)) {
            registerAfterCommitDelete(oldVttKey);
        }

        content.setVttStorageKey(finalKey);
        content.setVttFileName(finalFileName.length() <= 255 ? finalFileName : finalFileName.substring(0, 255));
        return LessonContentResponse.from(contents.saveAndFlush(content));
    }

    @Transactional
    public LessonContentResponse deleteSubtitle(UUID contentId) {
        LessonContent content = findOrThrow(contentId);
        requireNotDeleting(content);
        String oldKey = content.getVttStorageKey();
        content.setVttStorageKey(null);
        content.setVttFileName(null);
        LessonContent saved = contents.saveAndFlush(content);
        if (oldKey != null && !oldKey.isBlank()) {
            registerAfterCommitDelete(oldKey);
        }
        return LessonContentResponse.from(saved);
    }

    private void registerAfterCommitDelete(String objectKey) {
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            storageService.deleteObject(objectKey);
                        }
                    });
        } else {
            storageService.deleteObject(objectKey);
        }
    }

    static String convertSrtToWebVtt(String srt) {
        String body = srt.replace("\uFEFF", "").replace("\r\n", "\n").replace("\r", "\n");
        body = body.replaceAll("(\\d{2}:\\d{2}:\\d{2}),(\\d{3})\\s*-->\\s*(\\d{2}:\\d{2}:\\d{2}),(\\d{3})", "$1.$2 --> $3.$4");
        if (body.stripLeading().startsWith("WEBVTT")) {
            return body;
        }
        return "WEBVTT\n\n" + body.stripLeading();
    }

    // BRD v1.3 upload limits: video 2 GB, subtitles (.vtt/.srt) 5 MB, documents (PDF/DOCX/...) 20 MB.
    static final long MAX_VIDEO_BYTES = 2L * 1024 * 1024 * 1024;
    static final long MAX_SUBTITLE_BYTES = 5L * 1024 * 1024;
    static final long MAX_DOCUMENT_BYTES = 20L * 1024 * 1024;

    private void requireWithinLimit(ContentType type, String fileName, long bytes) {
        String name = fileName == null ? "" : fileName.toLowerCase();
        long max;
        String label;
        if (name.endsWith(".vtt") || name.endsWith(".srt")) { max = MAX_SUBTITLE_BYTES; label = "phụ đề (.vtt/.srt) tối đa 5 MB"; }
        else if (type == ContentType.VIDEO) { max = MAX_VIDEO_BYTES; label = "video tối đa 2 GB"; }
        else { max = MAX_DOCUMENT_BYTES; label = "tài liệu tối đa 20 MB"; }
        if (bytes > max) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Tệp quá lớn: " + label);
        }
    }

    private LessonContent findOrThrow(UUID contentId) {
        return contents.findByIdForUpdate(contentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Lesson content not found"));
    }

    private static void requireNotDeleting(LessonContent content) {
        if (content.getUploadStatus() == UploadStatus.DELETING
                || content.getUploadStatus() == UploadStatus.INVALIDATING) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION,
                    "Content is pending AI Tutor invalidation");
        }
    }
}
