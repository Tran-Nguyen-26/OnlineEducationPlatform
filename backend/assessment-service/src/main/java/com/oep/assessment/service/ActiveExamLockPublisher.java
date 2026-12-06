package com.oep.assessment.service;

import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.exam.ActiveExamLock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Publishes committed official-exam state; the primary database remains authoritative. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ActiveExamLockPublisher {
    private static final DefaultRedisScript<Long> DELETE_IF_SAME =
            new DefaultRedisScript<>(
                    "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) end return 0",
                    Long.class);
    private final StringRedisTemplate redis;

    public void started(QuizAttempt attempt) {
        if (!ActiveExamLock.blocksAi(attempt.getQuiz().getQuizType())) return;
        UUID studentId = attempt.getEnrollment().getStudent().getId();
        Instant expiresAt = attempt.getQuiz().getTimeLimitSeconds() == null
                ? attempt.getStartedAt().plus(Duration.ofHours(24))
                : attempt.getStartedAt().plusSeconds(attempt.getQuiz().getTimeLimitSeconds() + 30L);
        String key = ActiveExamLock.key(studentId);
        String value = ActiveExamLock.value(attempt.getId(), attempt.getQuiz().getQuizType(), expiresAt);
        afterCommit(() -> {
            try {
                long seconds = Math.max(60, Duration.between(Instant.now(), expiresAt).getSeconds());
                redis.opsForValue().set(key, value, Duration.ofSeconds(seconds));
            } catch (RuntimeException ex) {
                log.warn("Could not publish active exam lock: {}", ex.getClass().getSimpleName());
            }
        });
    }

    public void closed(QuizAttempt attempt) {
        if (!ActiveExamLock.blocksAi(attempt.getQuiz().getQuizType())) return;
        String key = ActiveExamLock.key(attempt.getEnrollment().getStudent().getId());
        Instant expiresAt = attempt.getQuiz().getTimeLimitSeconds() == null
                ? attempt.getStartedAt().plus(Duration.ofHours(24))
                : attempt.getStartedAt().plusSeconds(attempt.getQuiz().getTimeLimitSeconds() + 30L);
        String value = ActiveExamLock.value(attempt.getId(), attempt.getQuiz().getQuizType(), expiresAt);
        afterCommit(() -> {
            try {
                redis.execute(DELETE_IF_SAME, List.of(key), value);
            } catch (RuntimeException ex) {
                log.warn("Could not clear active exam lock: {}", ex.getClass().getSimpleName());
            }
        });
    }

    private static void afterCommit(Runnable callback) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            callback.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { callback.run(); }
        });
    }
}
