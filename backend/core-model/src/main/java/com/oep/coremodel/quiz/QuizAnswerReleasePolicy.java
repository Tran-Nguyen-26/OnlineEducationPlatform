package com.oep.coremodel.quiz;

import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.enums.QuizType;

import java.math.BigDecimal;
import java.time.Instant;

/** Shared answer-release gate for assessment results and AI mistake review. */
public final class QuizAnswerReleasePolicy {
    private QuizAnswerReleasePolicy() {}

    public static boolean canRelease(Quiz quiz, BigDecimal score, BigDecimal maxScore,
                                     int attemptNumber, Instant now) {
        if (!Boolean.TRUE.equals(quiz.getShowCorrectAnswers())) return false;
        QuizType type = quiz.getQuizType();
        if (type == QuizType.MASS_EXAM) {
            Instant releaseAt = quiz.getEndTime() != null ? quiz.getEndTime() : quiz.getDeadline();
            return releaseAt != null && !now.isBefore(releaseAt);
        }
        boolean passed = maxScore.signum() > 0
                && score.multiply(BigDecimal.valueOf(100))
                    .compareTo(maxScore.multiply(BigDecimal.valueOf(70))) >= 0;
        if (type == QuizType.POST_TEST) {
            int limit = quiz.getMaxAttempts();
            return passed || attemptNumber >= limit;
        }
        if (type == QuizType.MINI_QUIZ) return passed;
        return true;
    }
}
