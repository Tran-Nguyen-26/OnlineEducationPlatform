package com.oep.assessment.dto;

import com.oep.coremodel.enums.QuizAttemptStatus;

import java.util.UUID;

public record AttemptStatusResponse(
        UUID attemptId,
        QuizAttemptStatus status,
        AttemptResultResponse result) {
}
