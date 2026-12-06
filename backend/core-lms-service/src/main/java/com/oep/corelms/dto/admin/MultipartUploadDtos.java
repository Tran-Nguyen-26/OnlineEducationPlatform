package com.oep.corelms.dto.admin;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Positive;

import java.util.List;

/** DTOs for S3 Multipart Presigned Uploads used by large lesson media (> 100 MiB, M03 Wave 5). */
public final class MultipartUploadDtos {

    private MultipartUploadDtos() {}

    public record InitiateMultipartRequest(
            @NotBlank String fileName,
            @NotBlank String mimeType,
            @Positive long fileSize,
            Long partSizeBytes) {}

    public record PartUploadUrl(int partNumber, String uploadUrl) {}

    public record InitiateMultipartResponse(
            String uploadId,
            String objectKey,
            long partSizeBytes,
            int totalParts,
            List<PartUploadUrl> partUrls,
            long expiresInSeconds) {}

    public record RefreshPartUrlRequest(
            @NotBlank String uploadId,
            @NotBlank String objectKey,
            @Min(1) int partNumber) {}

    public record CompletedPartDto(
            @Min(1) int partNumber,
            @NotBlank String eTag) {}

    public record CompleteMultipartRequest(
            @NotBlank String uploadId,
            @NotBlank String objectKey,
            @Positive long fileSize,
            Integer durationSeconds,
            @NotEmpty @Valid List<CompletedPartDto> parts) {}

    public record AbortMultipartRequest(
            @NotBlank String uploadId,
            @NotBlank String objectKey) {}
}
