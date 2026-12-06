package com.oep.assessment;

import com.oep.assessment.service.ActiveExamLockPublisher;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.enums.QuizType;
import com.oep.coremodel.exam.ActiveExamLock;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class ActiveExamLockPublisherTest {
    @Test
    void writesOnlyAfterCommitAndClearsTheMatchingAttempt() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        ActiveExamLockPublisher publisher = new ActiveExamLockPublisher(redis);
        QuizAttempt attempt = attempt(QuizType.PRE_TEST);
        String key = ActiveExamLock.key(attempt.getEnrollment().getStudent().getId());

        TransactionSynchronizationManager.initSynchronization();
        try {
            publisher.started(attempt);
            verifyNoInteractions(values);
            for (TransactionSynchronization callback : TransactionSynchronizationManager.getSynchronizations()) {
                callback.afterCommit();
            }
            verify(values).set(eq(key), any(String.class), any(Duration.class));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }

        publisher.closed(attempt);
        verify(redis).execute(any(org.springframework.data.redis.core.script.RedisScript.class),
                eq(java.util.List.of(key)), any(String.class));
    }

    @Test
    void miniQuizDoesNotPublishAnExamLock() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ActiveExamLockPublisher publisher = new ActiveExamLockPublisher(redis);
        QuizAttempt attempt = attempt(QuizType.MINI_QUIZ);
        publisher.started(attempt);
        publisher.closed(attempt);
        verifyNoInteractions(redis);
    }

    private static QuizAttempt attempt(QuizType type) {
        User student = new User();
        student.setId(UUID.randomUUID());
        Enrollment enrollment = new Enrollment();
        enrollment.setStudent(student);
        Quiz quiz = new Quiz();
        quiz.setQuizType(type);
        quiz.setTimeLimitSeconds(600);
        QuizAttempt attempt = new QuizAttempt();
        attempt.setId(UUID.randomUUID());
        attempt.setQuiz(quiz);
        attempt.setEnrollment(enrollment);
        attempt.setStartedAt(Instant.now());
        return attempt;
    }
}
