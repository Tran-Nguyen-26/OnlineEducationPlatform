package com.oep.assessment.dto;

import com.oep.coremodel.enums.QuizGradingPolicy;
import com.oep.coremodel.enums.QuizType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record StudentQuizResponse(
        UUID id,
        QuizType quizType,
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
        BigDecimal bestScore) {
}
