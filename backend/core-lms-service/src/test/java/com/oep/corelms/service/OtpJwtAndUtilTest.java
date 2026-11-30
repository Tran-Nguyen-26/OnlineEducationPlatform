package com.oep.corelms.service;

import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.SignedJWT;
import com.oep.corelms.util.PasswordGenerator;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.enums.AccountStatus;
import com.oep.coremodel.enums.UserRole;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OtpJwtAndUtilTest {

    @Mock private StringRedisTemplate redis;
    @Mock private ValueOperations<String, String> valueOps;
    @Mock private HashOperations<String, Object, Object> hashOps;

    @InjectMocks
    private OtpService otpService;

    @BeforeEach
    void setUp() {
        lenient().when(redis.opsForValue()).thenReturn(valueOps);
        lenient().when(redis.opsForHash()).thenReturn(hashOps);
    }

    private static String sha256(String input) throws Exception {
        return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void otpService_createAndVerifyLifecycle() throws Exception {
        UUID userId = UUID.randomUUID();
        String cooldownKey = "auth:rate-limit:change-pwd-resend:" + userId;
        String hourlyKey = "auth:rate-limit:change-pwd-hourly:" + userId;
        String otpKey = "auth:otp:change-pwd:" + userId;

        when(redis.hasKey(cooldownKey)).thenReturn(true);
        when(redis.getExpire(cooldownKey, TimeUnit.SECONDS)).thenReturn(30L);
        assertThatThrownBy(() -> otpService.createOtpSession(userId, "bcrypt-hash"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.TOO_MANY_REQUESTS);

        when(redis.hasKey(cooldownKey)).thenReturn(false);
        when(valueOps.get(hourlyKey)).thenReturn("5");
        assertThatThrownBy(() -> otpService.createOtpSession(userId, "bcrypt-hash"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.TOO_MANY_REQUESTS);

        when(valueOps.get(hourlyKey)).thenReturn(null);
        String otp = otpService.createOtpSession(userId, "bcrypt-hash");
        assertThat(otp).matches("^[0-9]{6}$");

        when(valueOps.get(hourlyKey)).thenReturn("1");
        otpService.createOtpSession(userId, "bcrypt-hash");
        verify(valueOps).increment(hourlyKey);

        // Verify empty -> expired
        when(hashOps.entries(otpKey)).thenReturn(Map.of());
        assertThatThrownBy(() -> otpService.verifyOtpAndGetNewPasswordHash(userId, otp))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.OTP_EXPIRED);

        // Verify wrong OTP -> INVALID_OTP, then 5th attempt -> OTP_MAX_ATTEMPTS_EXCEEDED
        when(hashOps.entries(otpKey)).thenReturn(Map.of(
                "otp_hash", sha256(otp),
                "new_pwd_hash", "bcrypt-hash",
                "failed_attempts", "1"
        ));
        assertThatThrownBy(() -> otpService.verifyOtpAndGetNewPasswordHash(userId, "999999"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.INVALID_OTP);

        when(hashOps.entries(otpKey)).thenReturn(Map.of(
                "otp_hash", sha256(otp),
                "new_pwd_hash", "bcrypt-hash",
                "failed_attempts", "4"
        ));
        assertThatThrownBy(() -> otpService.verifyOtpAndGetNewPasswordHash(userId, "999999"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.OTP_MAX_ATTEMPTS_EXCEEDED);

        // Verify valid OTP
        when(hashOps.entries(otpKey)).thenReturn(Map.of(
                "otp_hash", sha256(otp),
                "new_pwd_hash", "bcrypt-hash",
                "failed_attempts", "0"
        ));
        String recoveredHash = otpService.verifyOtpAndGetNewPasswordHash(userId, otp);
        assertThat(recoveredHash).isEqualTo("bcrypt-hash");
        org.mockito.Mockito.verify(redis, org.mockito.Mockito.times(2)).delete(otpKey);

        when(redis.getExpire(otpKey, TimeUnit.SECONDS)).thenReturn(120L);
        assertThat(otpService.getOtpTtlSeconds(userId)).isEqualTo(120L);
        when(redis.getExpire(otpKey, TimeUnit.SECONDS)).thenReturn(-2L);
        assertThat(otpService.getOtpTtlSeconds(userId)).isZero();
        assertThat(otpService.getOtpTtlSecondsConstant()).isEqualTo(300);
        assertThat(otpService.getCooldownSecondsConstant()).isEqualTo(60);
    }

    @Test
    void jwtService_generatesVerifiableRs256TokenAndJwks() throws Exception {
        JwtService jwtService = new JwtService();
        ReflectionTestUtils.setField(jwtService, "issuer", "http://localhost:8081");
        ReflectionTestUtils.setField(jwtService, "accessTokenValidityMinutes", 60L);
        jwtService.init();

        User user = new User();
        user.setId(UUID.randomUUID());
        user.setEmail("admin@vnu.edu.vn");
        user.setRole(UserRole.ADMIN);
        user.setAccountStatus(AccountStatus.ACTIVE);

        String token = jwtService.generateAccessToken(user);
        SignedJWT parsed = SignedJWT.parse(token);

        assertThat(parsed.verify(new RSASSAVerifier(jwtService.getPublicKey()))).isTrue();
        assertThat(parsed.getJWTClaimsSet().getSubject()).isEqualTo(user.getId().toString());
        assertThat(parsed.getJWTClaimsSet().getStringClaim("email")).isEqualTo("admin@vnu.edu.vn");
        assertThat(parsed.getJWTClaimsSet().getStringClaim("role")).isEqualTo("ADMIN");
        assertThat(jwtService.getAccessTokenValiditySeconds()).isEqualTo(3600L);
        assertThat(jwtService.getJwkSetJson()).containsKey("keys");
    }

    @Test
    void passwordGenerator_enforcesComplexityAndMinimumLength() {
        String defaultPwd = PasswordGenerator.generateSecurePassword();
        assertThat(defaultPwd).hasSize(12);
        assertThat(defaultPwd).doesNotContain("I", "O", "l", "o", "0", "1");
        assertThat(defaultPwd).matches(".*[A-Z].*");
        assertThat(defaultPwd).matches(".*[a-z].*");
        assertThat(defaultPwd).matches(".*[2-9].*");
        assertThat(defaultPwd).matches(".*[!@#$%^&*].*");

        String shortFallback = PasswordGenerator.generateSecurePassword(4);
        assertThat(shortFallback).hasSize(12);

        String customPwd = PasswordGenerator.generateSecurePassword(16);
        assertThat(customPwd).hasSize(16);
    }
}
