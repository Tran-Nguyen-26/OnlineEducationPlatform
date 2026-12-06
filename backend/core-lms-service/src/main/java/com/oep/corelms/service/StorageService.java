package com.oep.corelms.service;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.model.AbortMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompleteMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompletedMultipartUpload;
import software.amazon.awssdk.services.s3.model.CompletedPart;
import software.amazon.awssdk.services.s3.model.CreateMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.Delete;
import software.amazon.awssdk.services.s3.model.DeleteObjectsRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Object;
import software.amazon.awssdk.services.s3.model.UploadPartRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.UploadPartPresignRequest;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** Generates presigned URLs so the browser uploads/downloads straight to/from the bucket (see StorageConfig). */
@Service
@RequiredArgsConstructor
public class StorageService {

    public record StoredObjectInfo(long sizeBytes, String mimeType) {
    }

    private final S3Presigner presigner;
    private final software.amazon.awssdk.services.s3.S3Client s3;

    @Value("${oep.storage.bucket}")
    private String bucket;

    @Value("${oep.storage.upload-url-ttl-seconds:900}")
    private long uploadUrlTtlSeconds;

    @Value("${oep.storage.view-url-ttl-seconds:600}")
    private long viewUrlTtlSeconds;

    /** Media URLs through the CDN live longer: a player fetches the playlist once and then reads segments for the whole video. */
    @Value("${oep.cdn.url-ttl-seconds:7200}")
    private long cdnUrlTtlSeconds;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private CdnUrlSigner cdn;

    public String newObjectKey(String fileName) {
        String safeName = fileName == null ? "file" : fileName.replaceAll("[^a-zA-Z0-9._-]", "_");
        return "lesson-contents/" + UUID.randomUUID() + "/" + safeName;
    }

    public String newSubtitleKey(UUID contentId, String fileName) {
        String safeName = fileName == null ? "subtitle.vtt" : fileName.replaceAll("[^a-zA-Z0-9._-]", "_");
        return "subtitles/" + contentId + "/" + UUID.randomUUID() + "/" + safeName;
    }

    public void putText(String objectKey, String contentType, String text) {
        s3.putObject(
                PutObjectRequest.builder().bucket(bucket).key(objectKey).contentType(contentType).build(),
                RequestBody.fromString(text, StandardCharsets.UTF_8));
    }

    /** contentType must match exactly what the client sends as the PUT Content-Type header, or MinIO rejects the signature. */
    /** Types that can execute in a browser or on a host: never accepted as uploads, whatever the caller claims. */
    private static final java.util.Set<String> BLOCKED_TYPES = java.util.Set.of(
            "text/html", "application/xhtml+xml", "image/svg+xml", "application/x-msdownload", "application/x-sh",
            "application/x-executable", "application/x-dosexec", "application/javascript", "text/javascript", "application/java-archive");

    private void validateUploadType(String objectKey, String contentType) {
        String ct = contentType == null ? "" : contentType.split(";", 2)[0].toLowerCase(java.util.Locale.ROOT).trim();
        if (BLOCKED_TYPES.contains(ct) || objectKey.toLowerCase(java.util.Locale.ROOT).matches(".*\\.(exe|sh|bat|cmd|msi|jar|html?|js|svg)$")) {
            throw new com.oep.coremodel.exception.BusinessException(com.oep.coremodel.exception.ErrorCode.VALIDATION_FAILED,
                    "Loại tệp này không được phép tải lên");
        }
    }

    public String presignUpload(String objectKey, String contentType) {
        validateUploadType(objectKey, contentType);
        PutObjectRequest putRequest = PutObjectRequest.builder()
                .bucket(bucket)
                .key(objectKey)
                .contentType(contentType)
                .build();
        PutObjectPresignRequest presignRequest = PutObjectPresignRequest.builder()
                .signatureDuration(Duration.ofSeconds(uploadUrlTtlSeconds))
                .putObjectRequest(putRequest)
                .build();
        return presigner.presignPutObject(presignRequest).url().toString();
    }

    public String initiateMultipartUpload(String objectKey, String contentType) {
        validateUploadType(objectKey, contentType);
        var response = s3.createMultipartUpload(CreateMultipartUploadRequest.builder()
                .bucket(bucket)
                .key(objectKey)
                .contentType(contentType)
                .build());
        return response.uploadId();
    }

    public String presignUploadPart(String objectKey, String uploadId, int partNumber) {
        UploadPartRequest partRequest = UploadPartRequest.builder()
                .bucket(bucket)
                .key(objectKey)
                .uploadId(uploadId)
                .partNumber(partNumber)
                .build();
        UploadPartPresignRequest presignRequest = UploadPartPresignRequest.builder()
                .signatureDuration(Duration.ofSeconds(uploadUrlTtlSeconds))
                .uploadPartRequest(partRequest)
                .build();
        return presigner.presignUploadPart(presignRequest).url().toString();
    }

    public void completeMultipartUpload(String objectKey, String uploadId, List<CompletedPart> parts) {
        List<CompletedPart> sorted = parts.stream()
                .sorted(Comparator.comparingInt(CompletedPart::partNumber))
                .toList();
        s3.completeMultipartUpload(CompleteMultipartUploadRequest.builder()
                .bucket(bucket)
                .key(objectKey)
                .uploadId(uploadId)
                .multipartUpload(CompletedMultipartUpload.builder().parts(sorted).build())
                .build());
    }

    public void abortMultipartUpload(String objectKey, String uploadId) {
        try {
            s3.abortMultipartUpload(AbortMultipartUploadRequest.builder()
                    .bucket(bucket)
                    .key(objectKey)
                    .uploadId(uploadId)
                    .build());
        } catch (RuntimeException ignored) {
            // best-effort abort cleanup
        }
    }

    public long uploadUrlTtlSeconds() {
        return uploadUrlTtlSeconds;
    }

    /** Real size of an uploaded object (null if it cannot be read) — the client-declared size is never trusted alone. */
    public Long objectSize(String objectKey) {
        try {
            return s3.headObject(software.amazon.awssdk.services.s3.model.HeadObjectRequest.builder().bucket(bucket).key(objectKey).build()).contentLength();
        } catch (RuntimeException e) {
            return null;
        }
    }

    public void deleteObject(String objectKey) {
        try {
            s3.deleteObject(software.amazon.awssdk.services.s3.model.DeleteObjectRequest.builder().bucket(bucket).key(objectKey).build());
        } catch (RuntimeException ignored) {
            // best effort: an orphan object is harmless, the content row is not marked AVAILABLE
        }
    }

    /** Deletes all HLS objects under an {@code hls/} prefix using paginated listObjectsV2 + batch deleteObjects. */
    public void deletePrefix(String prefix) {
        if (prefix == null || !prefix.startsWith("hls/")) {
            throw new IllegalArgumentException("HLS prefix must start with hls/");
        }
        String normalized = prefix.endsWith("/") ? prefix : prefix + "/";
        try {
            String continuationToken = null;
            do {
                var listReq = ListObjectsV2Request.builder()
                        .bucket(bucket)
                        .prefix(normalized)
                        .continuationToken(continuationToken)
                        .build();
                var res = s3.listObjectsV2(listReq);
                var contents = res.contents();
                if (contents != null && !contents.isEmpty()) {
                    var ids = contents.stream()
                            .map(S3Object::key)
                            .map(k -> ObjectIdentifier.builder().key(k).build())
                            .toList();
                    s3.deleteObjects(DeleteObjectsRequest.builder()
                            .bucket(bucket)
                            .delete(Delete.builder().objects(ids).quiet(true).build())
                            .build());
                }
                continuationToken = Boolean.TRUE.equals(res.isTruncated()) ? res.nextContinuationToken() : null;
            } while (continuationToken != null);
        } catch (RuntimeException ignored) {
            // best-effort cleanup post-commit
        }
    }

    /**
     * URL the browser uses to watch/read learning media. Video segments and lesson files go through CloudFront (signed URL,
     * edge-cached) when the CDN is configured; everything else, and every run without a CDN, uses an S3 presigned URL.
     */
    public String mediaViewUrl(String objectKey) {
        if (cdn != null && cdn.enabled() && (objectKey.startsWith("hls/") || objectKey.startsWith("lesson-contents/"))) {
            return cdn.sign(objectKey, cdnUrlTtlSeconds);
        }
        return presignView(objectKey);
    }

    public long viewUrlTtlSeconds() {
        return viewUrlTtlSeconds;
    }

    /** Small text objects (HLS playlists). */
    public String readText(String objectKey) {
        return s3.getObjectAsBytes(GetObjectRequest.builder().bucket(bucket).key(objectKey).build())
                .asUtf8String();
    }

    public String presignView(String objectKey) {
        GetObjectRequest getRequest = GetObjectRequest.builder().bucket(bucket).key(objectKey).build();
        GetObjectPresignRequest presignRequest = GetObjectPresignRequest.builder()
                .signatureDuration(Duration.ofSeconds(viewUrlTtlSeconds))
                .getObjectRequest(getRequest)
                .build();
        return presigner.presignGetObject(presignRequest).url().toString();
    }

    /** Verify the object actually uploaded before accepting an AI-eligible learning file. */
    public StoredObjectInfo inspectObject(String objectKey) {
        var response = s3.headObject(HeadObjectRequest.builder().bucket(bucket).key(objectKey).build());
        return new StoredObjectInfo(response.contentLength(), response.contentType());
    }
}
