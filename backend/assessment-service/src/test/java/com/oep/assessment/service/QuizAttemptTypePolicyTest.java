package com.oep.assessment.service;

import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.enums.QuizType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QuizAttemptTypePolicyTest {
    @Test
    void officialExamsAllowOneAttemptAndMiniQuizRemainsUnlimited() {
        Quiz quiz = new Quiz();
        quiz.setMaxAttempts(3);
        quiz.setQuizType(QuizType.POST_TEST);
        assertEquals(3, QuizAttemptService.effectiveMaxAttempts(quiz));
        quiz.setQuizType(QuizType.PRE_TEST);
        assertEquals(1, QuizAttemptService.effectiveMaxAttempts(quiz));
        quiz.setQuizType(QuizType.MASS_EXAM);
        assertEquals(1, QuizAttemptService.effectiveMaxAttempts(quiz));
        quiz.setQuizType(QuizType.MINI_QUIZ);
        assertEquals(Integer.MAX_VALUE, QuizAttemptService.effectiveMaxAttempts(quiz));
    }

    @Test
    void hidesAnswerDetailsUntilTheRelevantExamReleaseRuleIsMet() {
        Quiz quiz = new Quiz();
        quiz.setShowCorrectAnswers(true);
        quiz.setMaxAttempts(2);
        BigDecimal max = BigDecimal.TEN;
        Instant now = Instant.now();

        quiz.setQuizType(QuizType.POST_TEST);
        assertFalse(QuizAttemptService.canReleaseCorrectAnswers(quiz, BigDecimal.valueOf(6), max, 1, now));
        assertTrue(QuizAttemptService.canReleaseCorrectAnswers(quiz, BigDecimal.valueOf(7), max, 1, now));
        assertTrue(QuizAttemptService.canReleaseCorrectAnswers(quiz, BigDecimal.valueOf(6), max, 2, now));

        quiz.setQuizType(QuizType.MASS_EXAM);
        assertFalse(QuizAttemptService.canReleaseCorrectAnswers(quiz, max, max, 1, now));
        quiz.setDeadline(now.plusSeconds(1));
        assertFalse(QuizAttemptService.canReleaseCorrectAnswers(quiz, max, max, 1, now));
        quiz.setDeadline(now.minusSeconds(1));
        assertTrue(QuizAttemptService.canReleaseCorrectAnswers(quiz, max, max, 1, now));

        quiz.setQuizType(QuizType.MINI_QUIZ);
        assertFalse(QuizAttemptService.canReleaseCorrectAnswers(quiz, BigDecimal.valueOf(6), max, 10, now));
        assertTrue(QuizAttemptService.canReleaseCorrectAnswers(quiz, BigDecimal.valueOf(7), max, 10, now));
        quiz.setShowCorrectAnswers(false);
        assertFalse(QuizAttemptService.canReleaseCorrectAnswers(quiz, max, max, 10, now));
    }
}
