package com.oep.corelms.dto.flag;

import com.oep.coremodel.enums.ContentFlagCategory;
import com.oep.coremodel.enums.ContentFlagStatus;
import com.oep.coremodel.enums.ContentFlagTargetType;

import java.time.Instant;
import java.util.UUID;

public record ContentFlagResponse(
        UUID id,
        UUID courseId,
        ContentFlagTargetType targetType,
        UUID targetId,
        UUID reportedBy,
        String reportedByEmail,
        String reportedByName,
        ContentFlagCategory category,
        String description,
        ContentFlagStatus status,
        UUID resolvedBy,
        Instant resolvedAt,
        String resolutionNote,
        long version,
        Instant createdAt,
        Instant updatedAt) {
}
