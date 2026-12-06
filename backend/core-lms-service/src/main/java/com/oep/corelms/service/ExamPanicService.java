package com.oep.corelms.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;

/** Controls the Redis-backed Exam Panic Mode flag ({@code system:exam-panic}) consumed by api-gateway. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExamPanicService {

    public static final String PANIC_KEY = "system:exam-panic";
    private static final String DEFAULT_REASON = "Hệ thống đang ưu tiên băng thông cho kỳ thi tập trung. Vui lòng thử lại sau.";

    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;

    public record ExamPanicState(boolean enabled, String reason, Instant since) {}

    public record ExamPanicRequest(boolean enabled, String reason, Integer ttlMinutes) {}

    public ExamPanicState getState() {
        try {
            String raw = redis.opsForValue().get(PANIC_KEY);
            if (raw == null || raw.isBlank()) {
                return new ExamPanicState(false, null, null);
            }
            if ("true".equalsIgnoreCase(raw.trim()) || "1".equals(raw.trim())) {
                return new ExamPanicState(true, DEFAULT_REASON, null);
            }
            ExamPanicState parsed = mapper.readValue(raw, ExamPanicState.class);
            if (!parsed.enabled()) {
                return new ExamPanicState(false, null, null);
            }
            return parsed;
        } catch (Exception e) {
            log.warn("Failed to read {} from Redis: {}", PANIC_KEY, e.getMessage());
            return new ExamPanicState(false, null, null);
        }
    }

    public ExamPanicState setState(boolean enabled, String reason, Integer ttlMinutes) {
        if (!enabled) {
            redis.delete(PANIC_KEY);
            return new ExamPanicState(false, null, null);
        }
        String effectiveReason = (reason != null && !reason.isBlank()) ? reason.trim() : DEFAULT_REASON;
        ExamPanicState state = new ExamPanicState(true, effectiveReason, Instant.now());
        try {
            String payload = mapper.writeValueAsString(state);
            if (ttlMinutes != null && ttlMinutes > 0) {
                redis.opsForValue().set(PANIC_KEY, payload, Duration.ofMinutes(ttlMinutes));
            } else {
                redis.opsForValue().set(PANIC_KEY, payload);
            }
            return state;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to write exam panic state to Redis", e);
        }
    }
}
