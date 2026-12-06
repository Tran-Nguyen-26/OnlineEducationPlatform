package com.oep.assessment.service;

import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** Presigned upload/download URLs and real S3 headObject checks for assignment submission files. */
@Service
@RequiredArgsConstructor
public class StorageService {

    public record StoredObjectInfo(long sizeBytes, String mimeType) {}

    private final S3Presigner presigner;
    private final S3Client s3;

    @Value("${oep.storage.bucket}")
    private String bucket;

    @Value("${oep.storage.upload-url-ttl-seconds:900}")
    private long uploadUrlTtlSeconds;

    @Value("${oep.storage.view-url-ttl-seconds:600}")
    private long viewUrlTtlSeconds;

    public String newObjectKey(String fileName) {
        String trimmed = fileName == null ? "file" : fileName.trim();
        String safeName = trimmed.isEmpty() ? "file" : trimmed.replaceAll("[^a-zA-Z0-9._-]", "_");
        return "submissions/" + UUID.randomUUID() + "/" + safeName;
    }

    private static final Set<String> BLOCKED_TYPES = Set.of(
            "text/html", "application/xhtml+xml", "image/svg+xml", "application/x-msdownload", "application/x-sh",
            "application/x-executable", "application/x-dosexec", "application/javascript", "text/javascript",
            "application/java-archive", "application/xml", "text/xml", "application/x-httpd-php");

    public String presignUpload(String objectKey, String contentType) {
        String ct = contentType == null ? "" : contentType.split(";", 2)[0].toLowerCase(Locale.ROOT).trim();
        if (BLOCKED_TYPES.contains(ct)
                || objectKey.toLowerCase(Locale.ROOT).matches(".*\\.(exe|sh|bat|cmd|msi|jar|html?|xhtml|mjs|js|svg|ps1|vbs|php|jsp|xml)$")) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Loại tệp này không được phép tải lên");
        }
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

    public String presignView(String objectKey) {
        GetObjectRequest getRequest = GetObjectRequest.builder().bucket(bucket).key(objectKey).build();
        GetObjectPresignRequest presignRequest = GetObjectPresignRequest.builder()
                .signatureDuration(Duration.ofSeconds(viewUrlTtlSeconds))
                .getObjectRequest(getRequest)
                .build();
        return presigner.presignGetObject(presignRequest).url().toString();
    }

    public StoredObjectInfo inspectObject(String objectKey) {
        var response = s3.headObject(HeadObjectRequest.builder().bucket(bucket).key(objectKey).build());
        return new StoredObjectInfo(response.contentLength(), response.contentType());
    }

    /** Downloads up to {@code maxBytes} of an S3 object into memory, failing if the stream exceeds the cap. */
    public byte[] getObjectBytes(String objectKey, long maxBytes) {
        if (maxBytes <= 0) {
            throw new IllegalArgumentException("maxBytes must be positive");
        }
        try (ResponseInputStream<GetObjectResponse> in = s3.getObject(
                GetObjectRequest.builder().bucket(bucket).key(objectKey).build())) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            long total = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > maxBytes) {
                    throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Tệp vượt quá giới hạn dung lượng cho phép");
                }
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        } catch (BusinessException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Không thể đọc nội dung tệp đã tải lên");
        }
    }

    public void deleteObject(String objectKey) {
        try {
            s3.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(objectKey).build());
        } catch (RuntimeException ignored) {
            // best-effort cleanup
        }
    }
}
