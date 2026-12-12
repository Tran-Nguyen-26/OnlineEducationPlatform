package com.oep.assessment.service;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.oep.assessment.repository.QuizAttemptRepository;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.enums.QuizAttemptStatus;
import com.oep.coremodel.enums.QuizType;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Manages Single-Device Exam Lock {@code active_exam:{userId}} on Redis (DS-03) with DS-01 primary fallback (INV-12).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ActiveExamLockService {

    public static final String KEY_PREFIX = "active_exam:";
    private static final long LATE_GRACE_SECONDS = 30L;

    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;
    private final AuditTrail audit;
    private final QuizAttemptRepository attempts;

    public record ActiveExamPayload(
            @JsonAlias("attempt_id") UUID attemptId,
            @JsonAlias("quiz_id") UUID quizId,
            @JsonAlias("course_id") UUID courseId,
            @JsonAlias("quiz_type") String quizType,
            @JsonAlias("device_id") String deviceId,
            @JsonAlias("expires_at") String expiresAt) {}

    public void verifyDeviceAccessBeforeStart(
            UUID studentId,
            String effectiveDeviceId,
            boolean confirmHandover,
            String ipAddress,
            String userAgent) {
        ActiveExamPayload existing = readExistingLockOrFallback(studentId);
        if (existing == null) {
            return;
        }
        String existingDevice = existing.deviceId();
        if (existingDevice != null && existingDevice.equals(effectiveDeviceId)) {
            return;
        }
        if (!confirmHandover) {
            throw new BusinessException(ErrorCode.EXAM_LOCKED_OTHER_DEVICE,
                    "Bạn đang có phiên thi trên thiết bị khác. Vui lòng xác nhận hủy phiên cũ để tiếp tục.");
        }
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("attemptId", String.valueOf(existing.attemptId()));
        meta.put("quizId", String.valueOf(existing.quizId()));
        meta.put("oldDeviceId", existingDevice == null ? "unknown" : existingDevice);
        meta.put("newDeviceId", effectiveDeviceId);
        meta.put("ipAddress", ipAddress == null ? "unknown" : ipAddress);
        meta.put("userAgent", userAgent == null ? "unknown" : userAgent);
        meta.put("timestamp", Instant.now().toString());
        audit.record(studentId, "DEVICE_HANDOVER", "QUIZ_ATTEMPT", existing.attemptId(), meta);
    }

    public void writeLockAfterCommit(UUID studentId, Quiz quiz, QuizAttempt attempt, String effectiveDeviceId) {
        Instant expiresAt = computeExpiresAt(quiz, attempt);
        if (expiresAt == null) {
            return;
        }
        long ttlSeconds = Math.max(60L, Duration.between(Instant.now(), expiresAt).getSeconds());
        ActiveExamPayload payload = new ActiveExamPayload(
                attempt.getId(),
                quiz.getId(),
                quiz.getCourse().getId(),
                quiz.getQuizType() != null ? quiz.getQuizType().name() : QuizType.POST_TEST.name(),
                effectiveDeviceId,
                expiresAt.toString());

        runAfterCommit(() -> {
            try {
                redis.opsForValue().set(
                        KEY_PREFIX + studentId,
                        mapper.writeValueAsString(payload),
                        Duration.ofSeconds(ttlSeconds));
            } catch (Exception e) {
                log.warn("Could not write active_exam lock for {}: {}", studentId, e.getMessage());
            }
        });
    }

    public void releaseAfterCommit(UUID studentId, UUID attemptId) {
        runAfterCommit(() -> {
            try {
                String key = KEY_PREFIX + studentId;
                String raw = redis.opsForValue().get(key);
                if (raw == null || raw.isBlank()) {
                    return;
                }
                ActiveExamPayload existing = mapper.readValue(raw, ActiveExamPayload.class);
                if (existing.attemptId() == null || existing.attemptId().equals(attemptId)) {
                    redis.delete(key);
                }
            } catch (Exception e) {
                log.warn("Could not release active_exam lock for {}: {}", studentId, e.getMessage());
            }
        });
    }

    private ActiveExamPayload readExistingLockOrFallback(UUID studentId) {
        try {
            String raw = redis.opsForValue().get(KEY_PREFIX + studentId);
            if (raw != null && !raw.isBlank()) {
                ActiveExamPayload payload = mapper.readValue(raw, ActiveExamPayload.class);
                if (payload.expiresAt() == null || Instant.parse(payload.expiresAt()).isAfter(Instant.now())) {
                    return payload;
                }
            }
            return null;
        } catch (Exception redisErr) {
            log.warn("Redis unavailable checking active_exam for {}; falling back to DS-01: {}",
                    studentId, redisErr.getMessage());
            try {
                List<QuizAttempt> active = attempts.findByEnrollment_Student_IdAndStatus(studentId, QuizAttemptStatus.IN_PROGRESS);
                Instant now = Instant.now();
                for (QuizAttempt a : active) {
                    Instant exp = computeExpiresAt(a.getQuiz(), a);
                    if (exp != null && exp.isAfter(now)) {
                        String quizType = a.getQuiz().getQuizType() != null
                                ? a.getQuiz().getQuizType().name()
                                : QuizType.POST_TEST.name();
                        return new ActiveExamPayload(a.getId(), a.getQuiz().getId(),
                                a.getQuiz().getCourse().getId(), quizType, null, exp.toString());
                    }
                }
                return null;
            } catch (Exception dbErr) {
                throw new BusinessException(ErrorCode.EXAM_LOCK_UNAVAILABLE,
                        "Hệ thống kiểm tra trạng thái thi tạm thời gián đoạn, vui lòng thử lại sau");
            }
        }
    }

    public static Instant computeExpiresAt(Quiz quiz, QuizAttempt attempt) {
        if (quiz.getQuizType() == QuizType.MINI_QUIZ) {
            return null;
        }
        Instant startedAt = attempt.getStartedAt() != null ? attempt.getStartedAt() : Instant.now();
        Integer limit = quiz.getTimeLimitSeconds();
        if (quiz.getQuizType() == QuizType.MASS_EXAM) {
            Instant effectiveEnd = quiz.getEndTime();
            if (limit != null) {
                Instant byLimit = startedAt.plusSeconds(limit);
                effectiveEnd = (effectiveEnd == null || byLimit.isBefore(effectiveEnd)) ? byLimit : effectiveEnd;
            }
            return effectiveEnd == null ? null : effectiveEnd.plusSeconds(LATE_GRACE_SECONDS);
        }
        if (limit == null) {
            return null;
        }
        return startedAt.plusSeconds(limit + LATE_GRACE_SECONDS);
    }

    private static void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }
}
