package com.oep.assessment.dto;

import com.oep.coremodel.entity.assignment.AssignmentRubricCriterion;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record RubricCriterionResponse(
        UUID id,
        UUID assignmentId,
        String title,
        String description,
        BigDecimal maxPoints,
        int position,
        Instant createdAt) {
    public static RubricCriterionResponse from(AssignmentRubricCriterion c) {
        return new RubricCriterionResponse(
                c.getId(),
                c.getAssignment().getId(),
                c.getTitle(),
                c.getDescription(),
                c.getMaxPoints(),
                c.getPosition(),
                c.getCreatedAt());
    }
}
