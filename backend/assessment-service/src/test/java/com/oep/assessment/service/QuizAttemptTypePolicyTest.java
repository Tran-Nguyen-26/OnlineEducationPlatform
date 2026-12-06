package com.oep.assessment.service;

import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.enums.QuizType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
}
