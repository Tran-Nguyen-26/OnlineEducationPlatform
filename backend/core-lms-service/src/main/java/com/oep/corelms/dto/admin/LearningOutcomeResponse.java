package com.oep.corelms.dto.admin;

import com.oep.coremodel.entity.course.LearningOutcome;
import com.oep.coremodel.enums.BloomLevel;

import java.time.Instant;
import java.util.UUID;

public record LearningOutcomeResponse(
        UUID id,
        UUID courseId,
        String code,
        String title,
        String description,
        BloomLevel bloomLevel,
        int position,
        Instant createdAt,
        Instant updatedAt) {

    public static LearningOutcomeResponse from(LearningOutcome lo) {
        return new LearningOutcomeResponse(
                lo.getId(),
                lo.getCourse().getId(),
                lo.getCode(),
                lo.getTitle(),
                lo.getDescription(),
                lo.getBloomLevel(),
                lo.getPosition(),
                lo.getCreatedAt(),
                lo.getUpdatedAt());
    }
}
