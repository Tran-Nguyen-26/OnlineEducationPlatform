package com.oep.assessment.dto;

import com.oep.coremodel.enums.QuizAttemptStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record AttemptResultResponse(
        UUID attemptId,
        int attemptNumber,
        QuizAttemptStatus status,
        Instant submittedAt,
        BigDecimal score,
        List<QuestionResult> questionResults,
        int pendingManual,
        Boolean queued,
        List<String> socraticHints) {

    public AttemptResultResponse(
            UUID attemptId,
            int attemptNumber,
            QuizAttemptStatus status,
            Instant submittedAt,
            BigDecimal score,
            List<QuestionResult> questionResults,
            int pendingManual) {
        this(attemptId, attemptNumber, status, submittedAt, score, questionResults, pendingManual, false, null);
    }

    public record QuestionResult(UUID questionId, Boolean correct, BigDecimal awardedScore) {
    }
}
