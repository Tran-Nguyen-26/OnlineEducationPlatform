package com.oep.corelms.service;

import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/** Enforces per-student daily AI Tutor turn quota backed by Redis ({@code ai:quota:{userId}:{yyyyMMdd}}). */
@Slf4j
@Service
public class AiQuotaService {

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.BASIC_ISO_DATE;
    private static final Duration KEY_TTL = Duration.ofHours(48);

    public record QuotaDto(int used, int limit, int remaining, Instant resetAt) {
    }

    private final StringRedisTemplate redis;
    private final int dailyQuota;

    @Autowired
    public AiQuotaService(@Autowired(required = false) StringRedisTemplate redis,
                          @Value("${oep.ai-tutor.daily-quota:20}") int dailyQuota) {
        this.redis = redis;
        this.dailyQuota = Math.max(1, dailyQuota);
    }

    public QuotaDto consumeOrThrow(UUID userId) {
        if (redis == null) {
            return new QuotaDto(0, dailyQuota, dailyQuota, nextResetAt());
        }
        String key = quotaKey(userId);
        try {
            Long count = redis.opsForValue().increment(key);
            if (count == null) {
                return new QuotaDto(0, dailyQuota, dailyQuota, nextResetAt());
            }
            if (count == 1L) {
                redis.expire(key, KEY_TTL);
            }
            if (count > dailyQuota) {
                redis.opsForValue().decrement(key);
                throw new BusinessException(ErrorCode.AI_QUOTA_EXCEEDED,
                        "Bạn đã sử dụng hết " + dailyQuota + " lượt hỏi AI Tutor hôm nay. Vui lòng thử lại vào ngày mai.");
            }
            return toDto(count.intValue());
        } catch (DataAccessException ex) {
            log.warn("Redis unavailable during AI quota check for {}: {}", userId, ex.getMessage());
            return new QuotaDto(0, dailyQuota, dailyQuota, nextResetAt());
        }
    }

    public QuotaDto getQuota(UUID userId) {
        if (redis == null) {
            return new QuotaDto(0, dailyQuota, dailyQuota, nextResetAt());
        }
        try {
            String raw = redis.opsForValue().get(quotaKey(userId));
            int used = 0;
            if (raw != null && !raw.isBlank()) {
                used = Math.max(0, Integer.parseInt(raw.trim()));
            }
            return toDto(used);
        } catch (DataAccessException | NumberFormatException ex) {
            log.warn("Redis unavailable while reading AI quota for {}: {}", userId, ex.getMessage());
            return new QuotaDto(0, dailyQuota, dailyQuota, nextResetAt());
        }
    }

    static String quotaKey(UUID userId) {
        return "ai:quota:" + userId + ":" + LocalDate.now(ZoneOffset.UTC).format(DATE_FMT);
    }

    private QuotaDto toDto(int used) {
        int remaining = Math.max(0, dailyQuota - used);
        return new QuotaDto(used, dailyQuota, remaining, nextResetAt());
    }

    static Instant nextResetAt() {
        return LocalDate.now(ZoneOffset.UTC).plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
    }
}
