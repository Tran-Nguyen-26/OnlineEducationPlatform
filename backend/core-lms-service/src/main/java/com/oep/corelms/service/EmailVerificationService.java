package com.oep.corelms.service;

import com.oep.corelms.repository.EmailVerificationTokenRepository;
import com.oep.corelms.repository.UserRepository;
import com.oep.corelms.security.JwtTokenService;
import com.oep.coremodel.entity.identity.EmailVerificationToken;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.enums.AccountStatus;
import com.oep.coremodel.enums.VerificationPurpose;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Issues and verifies 6-digit OTP & link tokens for registration verification and dormant reactivation. */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmailVerificationService {

    public static final int MAX_OTP_ATTEMPTS = 5;
    private static final String COOLDOWN_PREFIX = "oep:otp-resend:cd:";
    private static final String HOURLY_PREFIX = "oep:otp-resend:hr:";

    private final SecureRandom random = new SecureRandom();
    private final EmailVerificationTokenRepository tokens;
    private final UserRepository users;
    private final JwtTokenService tokenService;
    private final EventNotifier notifier;
    private final AuditLogService audit;
    private final StringRedisTemplate redis;
    private final PlatformTransactionManager txManager;

    @Value("${oep.auth.verification-ttl-seconds:900}")
    private long verificationTtlSeconds;

    @Value("${oep.auth.otp-resend-cooldown-seconds:60}")
    private long resendCooldownSeconds;

    @Value("${oep.auth.otp-resend-hourly-limit:5}")
    private long resendHourlyLimit;

    @Value("${oep.auth.frontend-base-url:http://localhost:5173}")
    private String frontendBaseUrl;

    @Value("${oep.auth.dev-otp-log-enabled:false}")
    private boolean devOtpLogEnabled;

    public long verificationTtlSeconds() {
        return verificationTtlSeconds;
    }

    public long resendCooldownSeconds() {
        return resendCooldownSeconds;
    }

    @Transactional
    public void issueVerification(User user, VerificationPurpose purpose, boolean enforceRateLimit) {
        String email = normalizeEmail(user.getEmail());
        if (enforceRateLimit) {
            enforceResendRateLimit(email);
        }

        Instant now = Instant.now();
        tokens.invalidateUnused(user.getId(), purpose, now);

        String otp = String.format("%06d", random.nextInt(1_000_000));
        String rawToken = tokenService.generateRefreshTokenRaw();

        EmailVerificationToken entity = new EmailVerificationToken();
        entity.setUser(user);
        entity.setPurpose(purpose);
        entity.setOtpHash(hashOtp(user.getId(), purpose, otp));
        entity.setTokenHash(tokenService.hashToken(rawToken));
        entity.setExpiresAt(now.plusSeconds(verificationTtlSeconds));
        tokens.save(entity);

        long minutes = Math.max(1, verificationTtlSeconds / 60);
        String path = purpose == VerificationPurpose.REGISTER_VERIFY ? "/verify-email" : "/reactivate-account";
        String verifyUrl = frontendBaseUrl + path + "?token=" + rawToken + "&email=" + email;
        String eventType = purpose == VerificationPurpose.REGISTER_VERIFY
                ? "EMAIL_VERIFICATION" : "DORMANT_REACTIVATION";
        String title = purpose == VerificationPurpose.REGISTER_VERIFY
                ? "Xác thực tài khoản OEP của bạn"
                : "Kích hoạt lại tài khoản OEP đang ngủ đông";
        String message = String.format(
                "Mã OTP xác thực của bạn là: %s (có hiệu lực trong %d phút).%n"
                        + "Hoặc mở liên kết xác thực: %s",
                otp, minutes, verifyUrl);

        notifier.sendEmailDirect(
                user.getId(),
                eventType,
                title,
                message,
                eventType.toLowerCase(Locale.ROOT) + ":" + entity.getId());

        if (devOtpLogEnabled) {
            log.info("[DEV-ONLY] {} for email={} otp={} token={}", purpose, email, otp, rawToken);
        }
    }

    /** Verifies by one-click URL token or (email + 6-digit OTP). Always persists failed attempt_count increments. */
    public User verify(String rawEmail, String otp, String rawToken, VerificationPurpose purpose) {
        if ((rawToken == null || rawToken.isBlank())
                && (rawEmail == null || rawEmail.isBlank() || otp == null || otp.isBlank())) {
            throw new BusinessException(ErrorCode.INVALID_OTP, "Vui lòng cung cấp mã OTP hoặc liên kết xác thực");
        }

        record Outcome(User user, String errorMessage) {}

        TransactionTemplate tx = new TransactionTemplate(txManager);
        Outcome outcome = tx.execute(status -> {
            Instant now = Instant.now();
            EmailVerificationToken tokenEntity = resolveTokenForUpdate(rawEmail, rawToken, purpose);
            if (tokenEntity == null || tokenEntity.getPurpose() != purpose) {
                return new Outcome(null, "Mã xác thực không hợp lệ hoặc đã hết hạn");
            }
            if (tokenEntity.getUsedAt() != null || tokenEntity.getExpiresAt().isBefore(now)) {
                return new Outcome(null, "Mã xác thực đã được sử dụng hoặc đã hết hạn");
            }

            User user = tokenEntity.getUser();
            AccountStatus expectedStatus = purpose == VerificationPurpose.REGISTER_VERIFY
                    ? AccountStatus.PENDING_VERIFICATION : AccountStatus.DORMANT;
            if (user.getAccountStatus() != expectedStatus) {
                return new Outcome(null, "Trạng thái tài khoản không hợp lệ cho thao tác xác thực này");
            }

            boolean valid = false;
            if (rawToken != null && !rawToken.isBlank()) {
                valid = tokenService.hashToken(rawToken.trim()).equals(tokenEntity.getTokenHash());
            } else if (otp != null && !otp.isBlank()) {
                valid = hashOtp(user.getId(), purpose, otp.trim()).equals(tokenEntity.getOtpHash());
            }

            if (!valid) {
                int attempts = tokenEntity.getAttemptCount() + 1;
                tokenEntity.setAttemptCount(attempts);
                if (attempts >= MAX_OTP_ATTEMPTS) {
                    tokenEntity.setUsedAt(now);
                }
                tokens.save(tokenEntity);
                String msg = attempts >= MAX_OTP_ATTEMPTS
                        ? "Bạn đã nhập sai OTP quá 5 lần. Vui lòng yêu cầu mã xác thực mới."
                        : "Mã OTP không chính xác";
                return new Outcome(null, msg);
            }

            tokenEntity.setUsedAt(now);
            tokens.save(tokenEntity);

            user.setAccountStatus(AccountStatus.ACTIVE);
            if (purpose == VerificationPurpose.REGISTER_VERIFY) {
                user.setEmailVerifiedAt(now);
                audit.record(user.getId(), "EMAIL_VERIFIED", "USER", user.getId(), Map.of("email", user.getEmail()));
            } else {
                user.setDormantAt(null);
                user.setLastLoginAt(now);
                audit.record(user.getId(), "ACCOUNT_REACTIVATED", "USER", user.getId(), Map.of("email", user.getEmail()));
            }
            return new Outcome(users.save(user), null);
        });

        if (outcome == null || outcome.errorMessage() != null) {
            throw new BusinessException(ErrorCode.INVALID_OTP,
                    outcome == null ? "Không thể xác thực mã OTP" : outcome.errorMessage());
        }
        return outcome.user();
    }

    private EmailVerificationToken resolveTokenForUpdate(String rawEmail, String rawToken, VerificationPurpose purpose) {
        if (rawToken != null && !rawToken.isBlank()) {
            return tokens.findByTokenHashForUpdate(tokenService.hashToken(rawToken.trim())).orElse(null);
        }
        String email = normalizeEmail(rawEmail);
        User user = users.findByEmailIgnoreCase(email).orElse(null);
        if (user == null) {
            return null;
        }
        List<EmailVerificationToken> active = tokens.findActiveByUserAndPurposeForUpdate(user.getId(), purpose);
        return active.isEmpty() ? null : active.get(0);
    }

    private void enforceResendRateLimit(String email) {
        try {
            String cdKey = COOLDOWN_PREFIX + email;
            Boolean acquired = redis.opsForValue().setIfAbsent(cdKey, "1", Duration.ofSeconds(resendCooldownSeconds));
            if (Boolean.FALSE.equals(acquired)) {
                throw new BusinessException(ErrorCode.TOO_MANY_ATTEMPTS,
                        "Vui lòng chờ " + resendCooldownSeconds + " giây trước khi gửi lại mã xác thực");
            }
            String hrKey = HOURLY_PREFIX + email;
            Long count = redis.opsForValue().increment(hrKey);
            if (count != null && count == 1L) {
                redis.expire(hrKey, Duration.ofHours(1));
            }
            if (count != null && count > resendHourlyLimit) {
                throw new BusinessException(ErrorCode.TOO_MANY_ATTEMPTS,
                        "Bạn đã yêu cầu gửi lại mã quá " + resendHourlyLimit + " lần trong 1 giờ");
            }
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("Redis unavailable during OTP resend rate limit for {}: {}", email, ex.getMessage());
        }
    }

    private String hashOtp(UUID userId, VerificationPurpose purpose, String otp) {
        return tokenService.hashToken(userId + ":" + purpose.name() + ":" + otp);
    }

    private static String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }
}
