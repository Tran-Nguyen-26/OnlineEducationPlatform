package com.oep.assessment.dto;

import com.oep.coremodel.enums.QuizGradingPolicy;
import com.oep.coremodel.enums.QuizType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record StudentQuizResponse(
        UUID id,
        UUID courseId,
        UUID lessonId,
        String title,
        String description,
        Integer timeLimitSeconds,
        Instant deadline,
        Integer maxAttempts,
        QuizGradingPolicy gradingPolicy,
        boolean locked,
        int attemptsUsed,
        boolean canAttempt,
        boolean hasInProgress,
        boolean passed,
        BigDecimal bestScore,
        QuizType quizType,
        BigDecimal weightPercent,
        Instant startTime,
        Instant endTime,
        Instant lateEntryCutoff,
        boolean remediationRequired,
        Integer remediationVideoPercent,
        Instant cooldownUntil) {

    public StudentQuizResponse(
            UUID id,
            UUID courseId,
            UUID lessonId,
            String title,
            String description,
            Integer timeLimitSeconds,
            Instant deadline,
            Integer maxAttempts,
            QuizGradingPolicy gradingPolicy,
            boolean locked,
            int attemptsUsed,
            boolean canAttempt,
            boolean hasInProgress,
            boolean passed,
            BigDecimal bestScore,
            QuizType quizType,
            BigDecimal weightPercent) {
        this(id, courseId, lessonId, title, description, timeLimitSeconds, deadline, maxAttempts, gradingPolicy,
                locked, attemptsUsed, canAttempt, hasInProgress, passed, bestScore, quizType, weightPercent,
                null, null, null, false, null, null);
    }
}
