package com.oep.corelms.service;

import com.oep.corelms.dto.auth.AuthResponse;
import com.oep.corelms.dto.auth.ChangePasswordRequest;
import com.oep.corelms.dto.auth.DeviceSessionResponse;
import com.oep.corelms.dto.auth.DormantReactivateRequest;
import com.oep.corelms.dto.auth.LoginRequest;
import com.oep.corelms.dto.auth.MeResponse;
import com.oep.corelms.dto.admin.ResetLinkResponse;
import com.oep.corelms.dto.auth.RegisterRequest;
import com.oep.corelms.dto.auth.RegisterResponse;
import com.oep.corelms.dto.auth.VerifyEmailRequest;
import com.oep.corelms.repository.AuthIdentityRepository;
import com.oep.corelms.repository.PasswordResetTokenRepository;
import com.oep.corelms.repository.RefreshTokenRepository;
import com.oep.corelms.repository.UserProfileRepository;
import com.oep.corelms.repository.UserRepository;
import com.oep.corelms.security.JwtTokenService;
import com.oep.coremodel.entity.identity.AuthIdentity;
import com.oep.coremodel.entity.identity.PasswordResetToken;
import com.oep.coremodel.entity.identity.RefreshToken;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.identity.UserProfile;
import com.oep.coremodel.enums.AccountStatus;
import com.oep.coremodel.enums.AuthProvider;
import com.oep.coremodel.enums.UserRole;
import com.oep.coremodel.enums.VerificationPurpose;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Student self-registration + login/refresh/logout/change-password for every role. */
@Service
@RequiredArgsConstructor
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final long RESET_TOKEN_TTL_SECONDS = 1800; // 30 minutes
    private static final int MAX_ACTIVE_DEVICES = 3;

    public record ClientContext(String deviceId, String deviceInfo, String ipAddress, String userAgent) {
        public static final ClientContext DEFAULT = new ClientContext(null, null, null, null);
    }

    private final UserRepository users;
    private final AuthIdentityRepository authIdentities;
    private final UserProfileRepository userProfiles;
    private final RefreshTokenRepository refreshTokens;
    private final com.oep.corelms.security.TokenRevocationService tokenRevocation;
    private final com.oep.corelms.security.LoginAttemptService loginAttempts;
    private final AuditLogService audit;
    private final org.springframework.transaction.PlatformTransactionManager txManager;
    private final io.micrometer.core.instrument.MeterRegistry meters;
    private final PasswordResetTokenRepository passwordResetTokens;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenService tokenService;
    private final EmailVerificationService emailVerification;
    private final ExamLockCheckService examLockCheck;

    @Transactional
    public RegisterResponse register(RegisterRequest request) {
        String email = normalizeEmail(request.email());
        if (users.findByEmailIgnoreCase(email).isPresent()) {
            throw new BusinessException(ErrorCode.EMAIL_ALREADY_REGISTERED, "Email already registered");
        }

        User user = new User();
        user.setEmail(email);
        user.setRole(UserRole.STUDENT);
        user.setAccountStatus(AccountStatus.PENDING_VERIFICATION);
        user.setConsentAt(Instant.now());
        user = users.save(user);

        AuthIdentity identity = new AuthIdentity();
        identity.setUser(user);
        identity.setProvider(AuthProvider.LOCAL);
        identity.setPasswordHash(passwordEncoder.encode(request.password()));
        identity.setMustChangePassword(false);
        authIdentities.save(identity);

        UserProfile profile = new UserProfile();
        profile.setUser(user);
        profile.setFullName(request.fullName());
        userProfiles.save(profile);

        audit.record(user.getId(), "USER_REGISTERED", "USER", user.getId(), Map.of("email", email));
        emailVerification.issueVerification(user, VerificationPurpose.REGISTER_VERIFY, false);

        return new RegisterResponse(
                user.getId(),
                user.getEmail(),
                user.getAccountStatus().name(),
                emailVerification.verificationTtlSeconds(),
                emailVerification.resendCooldownSeconds());
    }

    public AuthResponse verifyEmail(VerifyEmailRequest request) {
        return verifyEmail(request, ClientContext.DEFAULT);
    }

    public AuthResponse verifyEmail(VerifyEmailRequest request, ClientContext ctx) {
        User user = emailVerification.verify(request.email(), request.otp(), request.token(), VerificationPurpose.REGISTER_VERIFY);
        TransactionTemplate tx = new TransactionTemplate(txManager);
        return tx.execute(s -> issueTokens(user, false, ctx));
    }

    @Transactional
    public void resendVerification(String rawEmail) {
        String email = normalizeEmail(rawEmail);
        users.findByEmailIgnoreCase(email)
                .filter(u -> u.getAccountStatus() == AccountStatus.PENDING_VERIFICATION)
                .ifPresent(u -> emailVerification.issueVerification(u, VerificationPurpose.REGISTER_VERIFY, true));
    }

    @Transactional
    public void requestDormantOtp(String rawEmail) {
        String email = normalizeEmail(rawEmail);
        users.findByEmailIgnoreCase(email)
                .filter(u -> u.getAccountStatus() == AccountStatus.DORMANT)
                .ifPresent(u -> emailVerification.issueVerification(u, VerificationPurpose.DORMANT_REACTIVATE, true));
    }

    public AuthResponse reactivateDormant(DormantReactivateRequest request) {
        return reactivateDormant(request, ClientContext.DEFAULT);
    }

    public AuthResponse reactivateDormant(DormantReactivateRequest request, ClientContext ctx) {
        User user = emailVerification.verify(request.email(), request.otp(), null, VerificationPurpose.DORMANT_REACTIVATE);
        TransactionTemplate tx = new TransactionTemplate(txManager);
        return tx.execute(s -> {
            boolean mustChange = authIdentities.findByUser_IdAndProvider(user.getId(), AuthProvider.LOCAL)
                    .map(AuthIdentity::isMustChangePassword)
                    .orElse(false);
            return issueTokens(user, mustChange, ctx);
        });
    }

    public AuthResponse login(LoginRequest request) {
        return login(request, ClientContext.DEFAULT);
    }

    /**
     * Deliberately NOT one big transaction: the bcrypt check takes ~100 ms of CPU, and holding a database connection
     * for that long capped login throughput at (pool size / 0.1 s) and exhausted the pool when a whole class logged in
     * at once. The lookup and the token issuing are separate short transactions; the hashing runs without a connection.
     */
    public AuthResponse login(LoginRequest request, ClientContext ctx) {
        String email = normalizeEmail(request.email());
        loginAttempts.assertNotLocked(email);
        TransactionTemplate tx = new TransactionTemplate(txManager);
        User[] found = new User[1];
        AuthIdentity[] foundIdentity = new AuthIdentity[1];
        tx.executeWithoutResult(s -> {
            found[0] = users.findByEmailIgnoreCase(email).orElse(null);
            foundIdentity[0] = found[0] == null ? null : authIdentities.findByUser_IdAndProvider(found[0].getId(), AuthProvider.LOCAL).orElse(null);
        });
        User user = found[0];
        AuthIdentity identity = foundIdentity[0];

        if (identity == null || identity.getPasswordHash() == null
                || !passwordEncoder.matches(request.password(), identity.getPasswordHash())) {
            meters.counter("oep.business.events", "type", "login_failed").increment();
            boolean locked = loginAttempts.recordFailure(email);
            if (user != null) {
                audit.recordIndependent(user.getId(), locked ? "ACCOUNT_LOCKED" : "LOGIN_FAILED", "USER", user.getId(), Map.of());
            }
            throw new BusinessException(ErrorCode.INVALID_CREDENTIALS, "Invalid email or password");
        }
        if (user.getAccountStatus() == AccountStatus.PENDING_VERIFICATION) {
            throw new BusinessException(ErrorCode.EMAIL_NOT_VERIFIED, "Vui lòng xác thực email trước khi đăng nhập");
        }
        if (user.getAccountStatus() == AccountStatus.DORMANT) {
            throw new BusinessException(ErrorCode.ACCOUNT_DORMANT, "Tài khoản đang ở trạng thái ngủ đông. Vui lòng xác thực OTP để kích hoạt lại.");
        }
        if (user.getAccountStatus() != AccountStatus.ACTIVE) {
            throw new BusinessException(ErrorCode.ACCOUNT_DISABLED, "Account is disabled");
        }

        String effectiveDeviceId = resolveDeviceId(request.deviceId(), ctx);
        ClientContext mergedCtx = new ClientContext(
                effectiveDeviceId,
                ctx == null ? null : ctx.deviceInfo(),
                ctx == null ? null : ctx.ipAddress(),
                ctx == null ? null : ctx.userAgent());

        // Single-Device Exam Lock (First-Wins, Fail-Closed)
        var activeExamOpt = examLockCheck.inspectActiveExamFailClosed(user.getId());
        boolean handoverRequested = Boolean.TRUE.equals(request.confirmExamHandover());
        if (activeExamOpt.isPresent()) {
            var activeExam = activeExamOpt.get();
            if (activeExam.deviceId() == null || !activeExam.deviceId().equals(effectiveDeviceId)) {
                if (!handoverRequested) {
                    throw new BusinessException(ErrorCode.EXAM_LOCKED_OTHER_DEVICE,
                            "Tài khoản đang làm bài kiểm tra trên thiết bị khác. Vui lòng xác nhận hủy phiên thiết bị cũ để tiếp tục.");
                }
            }
        }

        meters.counter("oep.business.events", "type", "login_success").increment();
        loginAttempts.reset(email);
        boolean mustChange = identity.isMustChangePassword();
        return tx.execute(s -> {
            User managed = users.findById(user.getId()).orElse(user);
            if (activeExamOpt.isPresent() && handoverRequested
                    && (activeExamOpt.get().deviceId() == null || !activeExamOpt.get().deviceId().equals(effectiveDeviceId))) {
                examLockCheck.executeHandover(
                        managed.getId(),
                        activeExamOpt.get(),
                        effectiveDeviceId,
                        mergedCtx.ipAddress(),
                        mergedCtx.userAgent());
            }
            managed.setLastLoginAt(Instant.now());
            users.save(managed);
            audit.record(managed.getId(), "LOGIN_SUCCESS", "USER", managed.getId(),
                    Map.of("deviceId", effectiveDeviceId));
            return issueTokens(managed, mustChange, mergedCtx);
        });
    }

    @Transactional
    public AuthResponse refresh(String rawRefreshToken) {
        return refresh(rawRefreshToken, ClientContext.DEFAULT);
    }

    @Transactional
    public AuthResponse refresh(String rawRefreshToken, ClientContext ctx) {
        RefreshToken existing = refreshTokens.findByTokenHashForUpdate(tokenService.hashToken(rawRefreshToken))
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_REFRESH_TOKEN, "Invalid refresh token"));
        if (existing.isRevoked() || existing.getExpiresAt().isBefore(Instant.now())) {
            throw new BusinessException(ErrorCode.INVALID_REFRESH_TOKEN, "Refresh token expired or revoked");
        }
        existing.setRevoked(true);
        refreshTokens.save(existing);
        tokenRevocation.revokeJti(existing.getAccessJti());

        User user = existing.getUser();
        if (user.getAccountStatus() != AccountStatus.ACTIVE) {
            throw new BusinessException(ErrorCode.ACCOUNT_DISABLED, "Account is disabled");
        }
        boolean mustChangePassword = authIdentities.findByUser_IdAndProvider(user.getId(), AuthProvider.LOCAL)
                .map(AuthIdentity::isMustChangePassword)
                .orElse(false);

        ClientContext refreshCtx = new ClientContext(
                existing.getDeviceId() != null ? existing.getDeviceId() : resolveDeviceId(null, ctx),
                ctx != null && ctx.deviceInfo() != null ? ctx.deviceInfo() : existing.getDeviceInfo(),
                ctx != null && ctx.ipAddress() != null ? ctx.ipAddress() : existing.getIpAddress(),
                ctx != null ? ctx.userAgent() : null);
        return issueTokens(user, mustChangePassword, refreshCtx);
    }

    @Transactional
    public void logout(UUID userId, String rawRefreshToken) {
        RefreshToken existing = refreshTokens.findByTokenHash(tokenService.hashToken(rawRefreshToken))
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_REFRESH_TOKEN, "Invalid refresh token"));
        if (!existing.getUser().getId().equals(userId)) {
            throw new BusinessException(ErrorCode.INVALID_REFRESH_TOKEN, "Invalid refresh token");
        }
        existing.setRevoked(true);
        refreshTokens.save(existing);
        tokenRevocation.revokeJti(existing.getAccessJti());
    }

    @Transactional(readOnly = true)
    public java.util.List<DeviceSessionResponse> listDevices(UUID userId, String currentJti, String currentDeviceId) {
        return refreshTokens.findByUser_IdAndRevokedFalseAndExpiresAtAfterOrderByLastUsedAtDesc(userId, Instant.now())
                .stream()
                .map(rt -> new DeviceSessionResponse(
                        rt.getId(),
                        rt.getDeviceId(),
                        rt.getDeviceInfo(),
                        rt.getIpAddress(),
                        rt.getCreatedAt(),
                        rt.getLastUsedAt(),
                        (currentJti != null && currentJti.equals(rt.getAccessJti()))
                                || (currentDeviceId != null && !currentDeviceId.isBlank() && currentDeviceId.equals(rt.getDeviceId()))))
                .toList();
    }

    @Transactional
    public void revokeDevice(UUID userId, UUID tokenId) {
        RefreshToken rt = refreshTokens.findByIdAndUser_Id(tokenId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Phiên thiết bị không tồn tại"));
        if (!rt.isRevoked()) {
            rt.setRevoked(true);
            refreshTokens.save(rt);
            tokenRevocation.revokeJti(rt.getAccessJti());
            audit.record(userId, "DEVICE_SIGNED_OUT", "USER", userId,
                    Map.of("deviceId", String.valueOf(rt.getDeviceId()), "tokenId", tokenId.toString()));
        }
    }

    @Transactional
    public AuthResponse changePassword(UUID userId, ChangePasswordRequest request) {
        AuthIdentity identity = authIdentities.findByUser_IdAndProvider(userId, AuthProvider.LOCAL)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Local credentials not found"));
        requireActiveAccount(identity.getUser());
        if (!passwordEncoder.matches(request.currentPassword(), identity.getPasswordHash())) {
            throw new BusinessException(ErrorCode.INVALID_CURRENT_PASSWORD, "Current password is incorrect");
        }
        identity.setPasswordHash(passwordEncoder.encode(request.newPassword()));
        identity.setMustChangePassword(false);
        authIdentities.save(identity);
        tokenRevocation.revokeAccessTokens(userId);
        audit.record(userId, "PASSWORD_CHANGED", "USER", userId, Map.of());
        // Fresh tokens: the old access token still carries must_change_password=true, which the gateway blocks on.
        return issueTokens(identity.getUser(), false, ClientContext.DEFAULT);
    }

    /**
     * Always returns normally whether or not the email exists, to avoid account enumeration.
     * No SMTP is configured yet (see GAPS.md G4), so the reset link is only logged here, standing in for
     * what a real email send would deliver. Admins can also mint a link directly — see {@link #adminGenerateResetToken}.
     */
    @Transactional
    public void forgotPassword(String rawEmail) {
        String email = normalizeEmail(rawEmail);
        users.findByEmailIgnoreCase(email)
                .filter(user -> user.getAccountStatus() == AccountStatus.ACTIVE)
                .ifPresent(user ->
                        authIdentities.findByUser_IdAndProvider(user.getId(), AuthProvider.LOCAL).ifPresent(identity -> {
                            issueResetToken(user);
                            log.info("Password reset requested for userId={} (expires in {} minutes)",
                                    user.getId(), RESET_TOKEN_TTL_SECONDS / 60);
                        }));
    }

    /** Admin-initiated reset: mints a token and hands the raw value back so an admin can relay it to the user. */
    @Transactional
    public ResetLinkResponse adminGenerateResetToken(UUID userId) {
        User user = users.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "User not found"));
        requireActiveAccount(user);
        authIdentities.findByUser_IdAndProvider(userId, AuthProvider.LOCAL)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Local credentials not found"));
        Instant expiresAt = Instant.now().plusSeconds(RESET_TOKEN_TTL_SECONDS);
        return new ResetLinkResponse(issueResetToken(user, expiresAt), expiresAt);
    }

    private String issueResetToken(User user) {
        return issueResetToken(user, Instant.now().plusSeconds(RESET_TOKEN_TTL_SECONDS));
    }

    private String issueResetToken(User user, Instant expiresAt) {
        String rawToken = tokenService.generateRefreshTokenRaw();
        PasswordResetToken resetToken = new PasswordResetToken();
        resetToken.setUser(user);
        resetToken.setTokenHash(tokenService.hashToken(rawToken));
        resetToken.setExpiresAt(expiresAt);
        passwordResetTokens.save(resetToken);
        return rawToken;
    }

    @Transactional
    public void resetPassword(String rawToken, String newPassword) {
        PasswordResetToken token = passwordResetTokens.findByTokenHashForUpdate(tokenService.hashToken(rawToken))
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_RESET_TOKEN, "Invalid or expired reset token"));
        if (token.isUsed() || token.getExpiresAt().isBefore(Instant.now())) {
            throw new BusinessException(ErrorCode.INVALID_RESET_TOKEN, "Invalid or expired reset token");
        }

        User user = token.getUser();
        requireActiveAccount(user);
        AuthIdentity identity = authIdentities.findByUser_IdAndProvider(user.getId(), AuthProvider.LOCAL)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Local credentials not found"));
        identity.setPasswordHash(passwordEncoder.encode(newPassword));
        identity.setMustChangePassword(false);
        authIdentities.save(identity);
        tokenRevocation.revokeAccessTokens(user.getId());

        token.setUsed(true);
        passwordResetTokens.save(token);

        // Force re-login everywhere, in case the account was compromised.
        refreshTokens.findByUser_IdAndRevokedFalse(user.getId())
                .forEach(rt -> {
                    rt.setRevoked(true);
                    tokenRevocation.revokeJti(rt.getAccessJti());
                });
    }

    @Transactional(readOnly = true)
    public MeResponse me(UUID userId) {
        User user = users.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "User not found"));
        boolean mustChangePassword = authIdentities.findByUser_IdAndProvider(userId, AuthProvider.LOCAL)
                .map(AuthIdentity::isMustChangePassword)
                .orElse(false);
        String fullName = userProfiles.findById(userId).map(UserProfile::getFullName).orElse(null);
        return new MeResponse(user.getId(), user.getEmail(), user.getRole().name(), fullName,
                mustChangePassword, user.getAccountStatus().name(), user.isRootAdmin());
    }

    private static void requireActiveAccount(User user) {
        if (user.getAccountStatus() == AccountStatus.PENDING_VERIFICATION) {
            throw new BusinessException(ErrorCode.EMAIL_NOT_VERIFIED, "Vui lòng xác thực email trước khi thực hiện thao tác này");
        }
        if (user.getAccountStatus() == AccountStatus.DORMANT) {
            throw new BusinessException(ErrorCode.ACCOUNT_DORMANT, "Tài khoản đang ở trạng thái ngủ đông. Vui lòng xác thực OTP để kích hoạt lại.");
        }
        if (user.getAccountStatus() != AccountStatus.ACTIVE) {
            throw new BusinessException(ErrorCode.ACCOUNT_DISABLED, "Account is disabled");
        }
    }

    private static String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(java.util.Locale.ROOT);
    }

    private static String resolveDeviceId(String bodyDeviceId, ClientContext ctx) {
        String raw = bodyDeviceId != null && !bodyDeviceId.isBlank()
                ? bodyDeviceId
                : (ctx != null && ctx.deviceId() != null && !ctx.deviceId().isBlank() ? ctx.deviceId() : "default-device");
        String trimmed = raw.trim();
        return trimmed.length() <= 128 ? trimmed : trimmed.substring(0, 128);
    }

    private AuthResponse issueTokens(User user, boolean mustChangePassword, ClientContext ctx) {
        String deviceId = resolveDeviceId(null, ctx);
        Instant now = Instant.now();

        java.util.List<RefreshToken> active = refreshTokens.findActiveForUpdate(user.getId(), now);
        java.util.List<RefreshToken> remaining = new java.util.ArrayList<>();
        for (RefreshToken rt : active) {
            if (deviceId.equals(rt.getDeviceId())) {
                rt.setRevoked(true);
                refreshTokens.save(rt);
                tokenRevocation.revokeJti(rt.getAccessJti());
            } else {
                remaining.add(rt);
            }
        }
        int idx = 0;
        while (remaining.size() - idx >= MAX_ACTIVE_DEVICES) {
            RefreshToken evicted = remaining.get(idx++);
            evicted.setRevoked(true);
            refreshTokens.save(evicted);
            tokenRevocation.revokeJti(evicted.getAccessJti());
            audit.record(user.getId(), "DEVICE_EVICTED", "USER", user.getId(),
                    Map.of("evictedDeviceId", String.valueOf(evicted.getDeviceId()), "newDeviceId", deviceId));
        }

        String jti = UUID.randomUUID().toString();
        String accessToken = tokenService.issueAccessToken(user, mustChangePassword, jti);
        String rawRefreshToken = tokenService.generateRefreshTokenRaw();

        RefreshToken refreshToken = new RefreshToken();
        refreshToken.setUser(user);
        refreshToken.setTokenHash(tokenService.hashToken(rawRefreshToken));
        refreshToken.setDeviceId(deviceId);
        String info = ctx == null ? null : (ctx.deviceInfo() != null ? ctx.deviceInfo() : ctx.userAgent());
        if (info != null && info.length() > 255) info = info.substring(0, 255);
        refreshToken.setDeviceInfo(info);
        if (ctx != null && ctx.ipAddress() != null) {
            String ip = ctx.ipAddress();
            refreshToken.setIpAddress(ip.length() <= 64 ? ip : ip.substring(0, 64));
        }
        refreshToken.setAccessJti(jti);
        refreshToken.setLastUsedAt(now);
        refreshToken.setExpiresAt(now.plusSeconds(tokenService.refreshTtlSeconds()));
        refreshTokens.save(refreshToken);

        return new AuthResponse(accessToken, rawRefreshToken, tokenService.accessTtlSeconds(),
                user.getRole().name(), mustChangePassword);
    }
}
