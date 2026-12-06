package com.oep.corelms.dto.admin;

import com.oep.coremodel.enums.QuizGradingPolicy;
import com.oep.coremodel.enums.QuizType;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record UpdateQuizRequest(
        @NotBlank @Size(max = 255) String title,
        String description,
        UUID lessonId,
        @Positive Integer timeLimitSeconds,
        Instant deadline,
        @Positive Integer maxAttempts,
        QuizGradingPolicy gradingPolicy,
        Boolean randomizeQuestions,
        Boolean randomizeAnswers,
        Boolean showScore,
        Boolean showCorrectAnswers,
        @jakarta.validation.constraints.Positive Integer randomQuestionCount,
        Long version,
        QuizType quizType,
        @DecimalMin("0.00") @DecimalMax("100.00") BigDecimal weightPercent,
        Instant startTime,
        Instant endTime,
        UUID moduleId) {

    public UpdateQuizRequest(String title, String description, UUID lessonId, Integer timeLimitSeconds,
                             Instant deadline, Integer maxAttempts, QuizGradingPolicy gradingPolicy,
                             Boolean randomizeQuestions, Boolean randomizeAnswers, Boolean showScore,
                             Boolean showCorrectAnswers, Integer randomQuestionCount, Long version) {
        this(title, description, lessonId, timeLimitSeconds, deadline, maxAttempts, gradingPolicy,
                randomizeQuestions, randomizeAnswers, showScore, showCorrectAnswers, randomQuestionCount,
                version, null, null, null, null, null);
    }

    public UpdateQuizRequest(String title, String description, UUID lessonId, Integer timeLimitSeconds,
                             Instant deadline, Integer maxAttempts, QuizGradingPolicy gradingPolicy,
                             Boolean randomizeQuestions, Boolean randomizeAnswers, Boolean showScore,
                             Boolean showCorrectAnswers, Integer randomQuestionCount, Long version,
                             QuizType quizType, BigDecimal weightPercent) {
        this(title, description, lessonId, timeLimitSeconds, deadline, maxAttempts, gradingPolicy,
                randomizeQuestions, randomizeAnswers, showScore, showCorrectAnswers, randomQuestionCount,
                version, quizType, weightPercent, null, null, null);
    }
}
