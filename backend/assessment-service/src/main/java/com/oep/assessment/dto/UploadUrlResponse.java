package com.oep.assessment.dto;

import java.util.UUID;

public record UploadUrlResponse(UUID fileId, String uploadUrl, String objectKey, long expiresInSeconds) {
}
