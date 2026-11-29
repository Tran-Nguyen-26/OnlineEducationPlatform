package com.oep.corelms.dto.admin;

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

    public static RubricCriterionResponse from(AssignmentRubricCriterion criterion) {
        return new RubricCriterionResponse(
                criterion.getId(),
                criterion.getAssignment().getId(),
                criterion.getTitle(),
                criterion.getDescription(),
                criterion.getMaxPoints(),
                criterion.getPosition(),
                criterion.getCreatedAt());
    }
}
