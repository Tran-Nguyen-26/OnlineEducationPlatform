package com.oep.corelms.service;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.oep.corelms.repository.QuizAttemptRepository;
import com.oep.corelms.repository.RefreshTokenRepository;
import com.oep.corelms.security.TokenRevocationService;
import com.oep.coremodel.entity.identity.RefreshToken;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.enums.QuizType;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Cross-domain anti-cheat check for active timed exams (INV-12).
 * Reads Redis {@code active_exam:{userId}}; if Redis is unavailable, falls back strictly to DS-01 primary;
 * if DS-01 also fails, throws 503 EXAM_LOCK_UNAVAILABLE (Fail-Closed).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExamLockCheckService {

    public static final String KEY_PREFIX = "active_exam:";
    private static final long LATE_GRACE_SECONDS = 30L;

    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;
    private final QuizAttemptRepository attempts;
    private final RefreshTokenRepository refreshTokens;
    private final TokenRevocationService tokenRevocation;
    private final AuditLogService audit;

    public record ActiveExamInfo(
            @JsonAlias("attempt_id") UUID attemptId,
            @JsonAlias("quiz_id") UUID quizId,
            @JsonAlias("course_id") UUID courseId,
            @JsonAlias("quiz_type") String quizType,
            @JsonAlias("device_id") String deviceId,
            @JsonAlias("expires_at") Instant expiresAt) {}

    /** Primary-routed (not readOnly) so DB fallback sees immediately committed quiz_attempts without replica lag. */
    @Transactional(propagation = Propagation.REQUIRED)
    public Optional<ActiveExamInfo> inspectActiveExamFailClosed(UUID userId) {
        try {
            String raw = redis.opsForValue().get(KEY_PREFIX + userId);
            if (raw != null && !raw.isBlank()) {
                ActiveExamInfo info = mapper.readValue(raw, ActiveExamInfo.class);
                if (info.expiresAt() == null || info.expiresAt().isAfter(Instant.now())) {
                    return Optional.of(info);
                }
            }
            return Optional.empty();
        } catch (Exception redisErr) {
            log.warn("Redis unavailable while checking active_exam for {}; falling back to DS-01 primary: {}",
                    userId, redisErr.getMessage());
            return fallbackToPrimaryDb(userId);
        }
    }

    private Optional<ActiveExamInfo> fallbackToPrimaryDb(UUID userId) {
        try {
            List<QuizAttempt> active = attempts.findActiveTimedAttempts(userId);
            Instant now = Instant.now();
            for (QuizAttempt a : active) {
                Quiz quiz = a.getQuiz();
                if (quiz.getQuizType() == QuizType.MINI_QUIZ) {
                    continue;
                }
                Instant expiresAt = computeExpiresAt(quiz, a);
                if (expiresAt != null && expiresAt.isAfter(now)) {
                    String quizType = quiz.getQuizType() != null ? quiz.getQuizType().name() : QuizType.POST_TEST.name();
                    return Optional.of(new ActiveExamInfo(
                            a.getId(),
                            quiz.getId(),
                            quiz.getCourse().getId(),
                            quizType,
                            null,
                            expiresAt));
                }
            }
            return Optional.empty();
        } catch (Exception dbErr) {
            log.error("DS-01 fallback failed for active_exam check on user {}: {}", userId, dbErr.getMessage());
            throw new BusinessException(ErrorCode.EXAM_LOCK_UNAVAILABLE,
                    "Hệ thống kiểm tra trạng thái thi tạm thời gián đoạn, vui lòng thử lại sau");
        }
    }

    /** Executes Device Handover inside the caller's transaction: revokes old device sessions, updates lock, records audit. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void executeHandover(UUID userId, ActiveExamInfo info, String newDeviceId, String ipAddress, String userAgent) {
        List<RefreshToken> previous = refreshTokens.findByUser_IdAndRevokedFalse(userId);
        for (RefreshToken rt : previous) {
            rt.setRevoked(true);
            tokenRevocation.revokeJti(rt.getAccessJti());
        }
        if (!previous.isEmpty()) {
            refreshTokens.saveAll(previous);
        }
        // Revoke pre-handover tokens only up to "now" (not now+1s), so the replacement token issued
        // immediately afterward in AuthService.issueTokens within the same second remains valid.
        tokenRevocation.revokeAccessTokens(userId);

        ActiveExamInfo updated = new ActiveExamInfo(
                info.attemptId(),
                info.quizId(),
                info.courseId(),
                info.quizType() == null ? "TIMED_QUIZ" : info.quizType(),
                newDeviceId,
                info.expiresAt());
        try {
            long ttlSec = info.expiresAt() == null
                    ? 60L
                    : Math.max(60L, Duration.between(Instant.now(), info.expiresAt()).getSeconds());
            redis.opsForValue().set(KEY_PREFIX + userId, mapper.writeValueAsString(updated), Duration.ofSeconds(ttlSec));
        } catch (Exception e) {
            log.warn("Could not update Redis active_exam handover for {}: {}", userId, e.getMessage());
        }

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("attemptId", String.valueOf(info.attemptId()));
        meta.put("quizId", String.valueOf(info.quizId()));
        meta.put("oldDeviceId", info.deviceId() == null ? "unknown" : info.deviceId());
        meta.put("newDeviceId", newDeviceId);
        meta.put("ipAddress", ipAddress == null ? "unknown" : ipAddress);
        meta.put("userAgent", userAgent == null ? "unknown" : userAgent);
        meta.put("timestamp", Instant.now().toString());
        audit.record(userId, "DEVICE_HANDOVER", "QUIZ_ATTEMPT", info.attemptId(), meta);
    }

    private Instant computeExpiresAt(Quiz quiz, QuizAttempt attempt) {
        Instant startedAt = attempt.getStartedAt();
        Integer limit = quiz.getTimeLimitSeconds();
        if (quiz.getQuizType() == QuizType.MASS_EXAM) {
            Instant effectiveEnd = quiz.getEndTime();
            if (limit != null && startedAt != null) {
                Instant byLimit = startedAt.plusSeconds(limit);
                effectiveEnd = (effectiveEnd == null || byLimit.isBefore(effectiveEnd)) ? byLimit : effectiveEnd;
            }
            return effectiveEnd == null ? null : effectiveEnd.plusSeconds(LATE_GRACE_SECONDS);
        }
        if (limit == null || startedAt == null) {
            return null;
        }
        return startedAt.plusSeconds(limit + LATE_GRACE_SECONDS);
    }
}
