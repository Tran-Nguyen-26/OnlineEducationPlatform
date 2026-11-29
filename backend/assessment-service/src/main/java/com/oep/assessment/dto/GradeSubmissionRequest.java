package com.oep.assessment.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** version = the submission version the grader was looking at (optimistic lock); lockToken required when actively claimed. */
public record GradeSubmissionRequest(
        @NotNull @PositiveOrZero BigDecimal score,
        String feedback,
        Long version,
        UUID lockToken,
        @Valid List<GradeRubricScoreItem> rubricScores) {

    public GradeSubmissionRequest(BigDecimal score, String feedback, Long version) {
        this(score, feedback, version, null, null);
    }
}
