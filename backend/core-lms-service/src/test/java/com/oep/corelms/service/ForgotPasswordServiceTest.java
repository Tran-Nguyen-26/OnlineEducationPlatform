package com.oep.corelms.service;

import com.oep.corelms.dto.auth.ForgotPasswordRequest;
import com.oep.corelms.dto.auth.ForgotPasswordResponse;
import com.oep.corelms.dto.auth.ForgotPasswordVerifyOtpRequest;
import com.oep.corelms.dto.auth.ForgotPasswordVerifyOtpResponse;
import com.oep.corelms.dto.auth.ResetPasswordRequest;
import com.oep.corelms.repository.AuthIdentityRepository;
import com.oep.corelms.repository.RefreshTokenRepository;
import com.oep.corelms.repository.UserProfileRepository;
import com.oep.corelms.repository.UserRepository;
import com.oep.coremodel.constant.MessagingConstants;
import com.oep.coremodel.entity.identity.AuthIdentity;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.identity.UserProfile;
import com.oep.coremodel.enums.AccountStatus;
import com.oep.coremodel.enums.AuthProvider;
import com.oep.coremodel.enums.UserRole;
import com.oep.coremodel.event.ForgotPasswordEmailEvent;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ForgotPasswordServiceTest {

    @Mock private UserRepository userRepository;
    @Mock private UserProfileRepository userProfileRepository;
    @Mock private AuthIdentityRepository authIdentityRepository;
    @Mock private RefreshTokenRepository refreshTokenRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private RedisTemplate<String, String> redisTemplate;
    @Mock private ValueOperations<String, String> valueOps;
    @Mock private HashOperations<String, Object, Object> hashOps;
    @Mock private RabbitTemplate rabbitTemplate;

    @InjectMocks
    private ForgotPasswordService forgotPasswordService;

    @BeforeEach
    void setUp() {
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOps);
        lenient().when(redisTemplate.opsForHash()).thenReturn(hashOps);
    }

    private static String sha256(String raw) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(digest);
    }

    @Test
    void forgotPassword_unknownOrDisabledEmail_returnsSilentResponse() {
        when(userRepository.findByEmail("ab@vnu.edu.vn")).thenReturn(Optional.empty());
        ForgotPasswordResponse r1 = forgotPasswordService.forgotPassword(new ForgotPasswordRequest("ab@vnu.edu.vn"));
        assertThat(r1.cooldownSeconds()).isZero();
        assertThat(r1.emailMasked()).isEqualTo("ab@vnu.edu.vn");

        User disabled = new User();
        disabled.setId(UUID.randomUUID());
        disabled.setEmail("student@vnu.edu.vn");
        disabled.setAccountStatus(AccountStatus.DISABLED);
        when(userRepository.findByEmail("student@vnu.edu.vn")).thenReturn(Optional.of(disabled));

        ForgotPasswordResponse r2 = forgotPasswordService.forgotPassword(new ForgotPasswordRequest("  STUDENT@vnu.edu.vn "));
        assertThat(r2.cooldownSeconds()).isZero();
        assertThat(r2.emailMasked()).isEqualTo("st***@vnu.edu.vn");
        verify(rabbitTemplate, never()).convertAndSend(anyString(), anyString(), any(Object.class));
    }

    @Test
    void forgotPassword_googleOnlyAccount_returnsGoogleHintWithoutOtp() {
        UUID userId = UUID.randomUUID();
        User user = new User();
        user.setId(userId);
        user.setEmail("googleuser@vnu.edu.vn");
        user.setAccountStatus(AccountStatus.ACTIVE);
        when(userRepository.findByEmail("googleuser@vnu.edu.vn")).thenReturn(Optional.of(user));
        when(authIdentityRepository.findByUserIdAndProvider(userId, AuthProvider.LOCAL)).thenReturn(Optional.empty());

        ForgotPasswordResponse resp = forgotPasswordService.forgotPassword(new ForgotPasswordRequest("googleuser@vnu.edu.vn"));

        assertThat(resp.cooldownSeconds()).isZero();
        assertThat(resp.message()).contains("Google");
        verify(rabbitTemplate, never()).convertAndSend(anyString(), anyString(), any(Object.class));
    }

    @Test
    void forgotPassword_cooldownActiveOrHourlyLimitExceeded_throwsTooManyRequests() {
        UUID userId = UUID.randomUUID();
        User user = new User();
        user.setId(userId);
        user.setEmail("user@vnu.edu.vn");
        user.setAccountStatus(AccountStatus.ACTIVE);
        when(userRepository.findByEmail("user@vnu.edu.vn")).thenReturn(Optional.of(user));
        when(authIdentityRepository.findByUserIdAndProvider(userId, AuthProvider.LOCAL)).thenReturn(Optional.of(new AuthIdentity()));

        when(redisTemplate.hasKey("auth:cooldown:forgot-password:user@vnu.edu.vn")).thenReturn(true);
        when(redisTemplate.getExpire("auth:cooldown:forgot-password:user@vnu.edu.vn", TimeUnit.SECONDS)).thenReturn(42L);

        assertThatThrownBy(() -> forgotPasswordService.forgotPassword(new ForgotPasswordRequest("user@vnu.edu.vn")))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.TOO_MANY_REQUESTS);

        when(redisTemplate.hasKey("auth:cooldown:forgot-password:user@vnu.edu.vn")).thenReturn(false);
        when(valueOps.get("auth:rate-limit:forgot-password:user@vnu.edu.vn")).thenReturn("10");

        assertThatThrownBy(() -> forgotPasswordService.forgotPassword(new ForgotPasswordRequest("user@vnu.edu.vn")))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.TOO_MANY_REQUESTS);
    }

    @Test
    void forgotPassword_validLocalUser_persistsOtpAndPublishesEvent() {
        UUID userId = UUID.randomUUID();
        User user = new User();
        user.setId(userId);
        user.setEmail("active@vnu.edu.vn");
        user.setAccountStatus(AccountStatus.ACTIVE);
        UserProfile profile = new UserProfile();
        profile.setFullName("Le Van C");

        when(userRepository.findByEmail("active@vnu.edu.vn")).thenReturn(Optional.of(user));
        when(authIdentityRepository.findByUserIdAndProvider(userId, AuthProvider.LOCAL)).thenReturn(Optional.of(new AuthIdentity()));
        when(redisTemplate.hasKey("auth:cooldown:forgot-password:active@vnu.edu.vn")).thenReturn(false);
        when(valueOps.get("auth:rate-limit:forgot-password:active@vnu.edu.vn")).thenReturn("2");
        when(userProfileRepository.findById(userId)).thenReturn(Optional.of(profile));

        ForgotPasswordResponse resp = forgotPasswordService.forgotPassword(new ForgotPasswordRequest("active@vnu.edu.vn"));

        assertThat(resp.cooldownSeconds()).isEqualTo(60L);
        assertThat(resp.expiresInSeconds()).isEqualTo(300L);
        verify(valueOps).increment("auth:rate-limit:forgot-password:active@vnu.edu.vn");

        ArgumentCaptor<ForgotPasswordEmailEvent> captor = ArgumentCaptor.forClass(ForgotPasswordEmailEvent.class);
        verify(rabbitTemplate).convertAndSend(eq(MessagingConstants.EXCHANGE), eq(MessagingConstants.RK_FORGOT_PASSWORD_EMAIL), captor.capture());
        assertThat(captor.getValue().eventType()).isEqualTo("FORGOT_PASSWORD_OTP");
        assertThat(captor.getValue().otpCode()).hasSize(6);
    }

    @Test
    void verifyForgotPasswordOtp_expiredWrongMaxAttemptsAndValidFlows() throws Exception {
        String email = "active@vnu.edu.vn";
        String otpKey = "auth:otp:forgot-password:" + email;

        when(redisTemplate.hasKey(otpKey)).thenReturn(false);
        assertThatThrownBy(() -> forgotPasswordService.verifyForgotPasswordOtp(new ForgotPasswordVerifyOtpRequest(email, "123456")))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.OTP_EXPIRED);

        // Pre-exceeded attempts
        when(redisTemplate.hasKey(otpKey)).thenReturn(true);
        when(hashOps.get(otpKey, "otp_hash")).thenReturn(sha256("654321"));
        when(hashOps.get(otpKey, "user_id")).thenReturn(UUID.randomUUID().toString());
        when(hashOps.get(otpKey, "failed_attempts")).thenReturn("5");
        assertThatThrownBy(() -> forgotPasswordService.verifyForgotPasswordOtp(new ForgotPasswordVerifyOtpRequest(email, "654321")))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.OTP_MAX_ATTEMPTS_EXCEEDED);

        // Wrong OTP with remaining attempts
        when(hashOps.get(otpKey, "failed_attempts")).thenReturn("1");
        assertThatThrownBy(() -> forgotPasswordService.verifyForgotPasswordOtp(new ForgotPasswordVerifyOtpRequest(email, "000000")))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.INVALID_OTP);

        // Wrong OTP on 5th attempt
        when(hashOps.get(otpKey, "failed_attempts")).thenReturn("4");
        assertThatThrownBy(() -> forgotPasswordService.verifyForgotPasswordOtp(new ForgotPasswordVerifyOtpRequest(email, "000000")))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.OTP_MAX_ATTEMPTS_EXCEEDED);

        // Correct OTP
        UUID uid = UUID.randomUUID();
        when(hashOps.get(otpKey, "user_id")).thenReturn(uid.toString());
        when(hashOps.get(otpKey, "failed_attempts")).thenReturn("0");
        ForgotPasswordVerifyOtpResponse ok = forgotPasswordService.verifyForgotPasswordOtp(
                new ForgotPasswordVerifyOtpRequest(email, "654321"));
        assertThat(ok.resetToken()).isNotBlank();
        assertThat(ok.expiresInSeconds()).isEqualTo(600L);
        verify(redisTemplate).expire(eq("auth:reset-token:" + ok.resetToken()), eq(Duration.ofSeconds(600)));
    }

    @Test
    void resetPassword_mismatchInvalidTokenAndSuccessFlows() {
        assertThatThrownBy(() -> forgotPasswordService.resetPassword(
                new ResetPasswordRequest("tok", "NewPass@123", "Mismatch@123")))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.PASSWORD_CONFIRMATION_MISMATCH);

        when(redisTemplate.hasKey("auth:reset-token:bad")).thenReturn(false);
        assertThatThrownBy(() -> forgotPasswordService.resetPassword(
                new ResetPasswordRequest("bad", "NewPass@123", "NewPass@123")))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.INVALID_RESET_TOKEN);

        UUID userId = UUID.randomUUID();
        String key = "auth:reset-token:good";
        when(redisTemplate.hasKey(key)).thenReturn(true);
        when(hashOps.get(key, "user_id")).thenReturn(userId.toString());
        when(hashOps.get(key, "email")).thenReturn("active@vnu.edu.vn");

        AuthIdentity identity = new AuthIdentity();
        identity.setMustChangePassword(true);
        when(authIdentityRepository.findByUserIdAndProvider(userId, AuthProvider.LOCAL)).thenReturn(Optional.of(identity));
        when(passwordEncoder.encode("NewPass@123")).thenReturn("encoded-hash");
        when(userProfileRepository.findById(userId)).thenReturn(Optional.empty());

        forgotPasswordService.resetPassword(new ResetPasswordRequest("good", "NewPass@123", "NewPass@123"));

        assertThat(identity.getPasswordHash()).isEqualTo("encoded-hash");
        assertThat(identity.isMustChangePassword()).isFalse();
        verify(redisTemplate).delete(key);
        verify(refreshTokenRepository).revokeAllByUserId(userId);
        verify(rabbitTemplate).convertAndSend(eq(MessagingConstants.EXCHANGE), eq(MessagingConstants.RK_FORGOT_PASSWORD_EMAIL), any(ForgotPasswordEmailEvent.class));
    }
}
