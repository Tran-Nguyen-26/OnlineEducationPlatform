package com.oep.corelms.dto.admin;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record UpdateAssignmentRequest(
        @NotBlank @Size(max = 255) String title,
        String instructions,
        UUID lessonId,
        Instant deadline,
        @Positive Integer maxSubmissions,
        Boolean allowLateSubmission,
        Boolean allowText,
        Boolean allowFiles,
        @Positive BigDecimal maxScore,
        Boolean blindGrading,
        @DecimalMin("0.00") @DecimalMax("100.00") BigDecimal weightPercent) {

    public UpdateAssignmentRequest(String title, String instructions, UUID lessonId, Instant deadline,
                                   Integer maxSubmissions, Boolean allowLateSubmission, Boolean allowText,
                                   Boolean allowFiles, BigDecimal maxScore, Boolean blindGrading) {
        this(title, instructions, lessonId, deadline, maxSubmissions, allowLateSubmission, allowText,
                allowFiles, maxScore, blindGrading, null);
    }
}
