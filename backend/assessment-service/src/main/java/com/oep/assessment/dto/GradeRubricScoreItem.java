package com.oep.assessment.dto;

import com.oep.coremodel.entity.assignment.AssignmentGradeRubricScore;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import java.math.BigDecimal;
import java.util.UUID;

/** Snapshot of one rubric criterion score awarded on an assignment grade. */
public record GradeRubricScoreItem(
        UUID criterionId,
        @NotBlank String criterionTitle,
        @NotNull @PositiveOrZero BigDecimal maxPoints,
        @NotNull @PositiveOrZero BigDecimal awardedPoints,
        String comment,
        Integer position) {

    public static GradeRubricScoreItem from(AssignmentGradeRubricScore entity) {
        return new GradeRubricScoreItem(
                entity.getCriterionId(),
                entity.getCriterionTitle(),
                entity.getMaxPoints(),
                entity.getAwardedPoints(),
                entity.getComment(),
                entity.getPosition());
    }
}
