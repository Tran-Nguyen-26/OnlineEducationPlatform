package com.oep.corelms.security;

import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.UUID;

/**
 * Brute-force guard for invite/extension code redemption (FR-011, NFR-SEC-01):
 * 5 wrong attempts within 15 minutes locks code entry for 30 minutes per user.
 * Fails open if Redis is unavailable.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InviteCodeAttemptService {

    private final StringRedisTemplate redis;

    @Value("${oep.security.invite-code.max-failures:5}") private int maxFailures = 5;
    @Value("${oep.security.invite-code.window-minutes:15}") private int windowMinutes = 15;
    @Value("${oep.security.invite-code.lock-minutes:30}") private int lockMinutes = 30;

    public void assertNotLocked(UUID userId) {
        if (userId == null) return;
        try {
            Long ttl = redis.getExpire(lockKey(userId));
            if (ttl != null && ttl > 0) {
                throw new BusinessException(ErrorCode.TOO_MANY_ATTEMPTS,
                        "Nhập sai mã quá nhiều lần. Vui lòng thử lại sau " + (ttl / 60 + 1) + " phút");
            }
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Invite code lock check skipped (Redis unavailable): {}", e.getMessage());
        }
    }

    /** Records an invalid code guess; returns true when lock triggers. */
    public boolean recordFailure(UUID userId) {
        if (userId == null) return false;
        try {
            String fk = failKey(userId);
            Long n = redis.opsForValue().increment(fk);
            if (n != null && n == 1) {
                redis.expire(fk, Duration.ofMinutes(windowMinutes));
            }
            if (n != null && n >= maxFailures) {
                redis.opsForValue().set(lockKey(userId), "1", Duration.ofMinutes(lockMinutes));
                redis.delete(fk);
                return true;
            }
        } catch (Exception e) {
            log.warn("Invite code failure not counted (Redis unavailable): {}", e.getMessage());
        }
        return false;
    }

    public void reset(UUID userId) {
        if (userId == null) return;
        try {
            redis.delete(failKey(userId));
            redis.delete(lockKey(userId));
        } catch (Exception ignored) { /* best effort */ }
    }

    private static String failKey(UUID userId) { return "oep:code-fail:" + userId; }
    private static String lockKey(UUID userId) { return "oep:code-lock:" + userId; }
}
