package com.oep.corelms;

import com.oep.corelms.config.MinioBucketInitializer;
import com.oep.corelms.dto.auth.DormantOtpRequest;
import com.oep.corelms.dto.auth.DormantReactivateRequest;
import com.oep.corelms.dto.auth.LoginRequest;
import com.oep.corelms.dto.auth.RegisterRequest;
import com.oep.corelms.dto.auth.VerifyEmailRequest;
import com.oep.corelms.repository.EmailVerificationTokenRepository;
import com.oep.corelms.repository.OutboxEventRepository;
import com.oep.corelms.repository.UserRepository;
import com.oep.corelms.security.JwtTokenService;
import com.oep.corelms.service.AuthService;
import com.oep.corelms.service.EmailVerificationService;
import com.oep.coremodel.constant.MessagingConstants;
import com.oep.coremodel.enums.AccountStatus;
import com.oep.coremodel.enums.VerificationPurpose;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "oep.storage.endpoint=http://localhost:9000",
        "oep.storage.access-key=oep",
        "oep.storage.secret-key=oep_secret",
        "oep.storage.bucket=oep-content",
        "spring.rabbitmq.listener.simple.auto-startup=false",
        "oep.auth.otp-resend-cooldown-seconds=60",
        "oep.auth.dev-otp-log-enabled=false"
})
@Testcontainers(disabledWithoutDocker = true)
class Wave1IdentityVerificationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.14");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @MockBean
    private MinioBucketInitializer minioBucketInitializer;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("oep.datasource.primary.jdbc-url", POSTGRES::getJdbcUrl);
        registry.add("oep.datasource.primary.username", POSTGRES::getUsername);
        registry.add("oep.datasource.primary.password", POSTGRES::getPassword);
        registry.add("oep.datasource.replica.jdbc-url", POSTGRES::getJdbcUrl);
        registry.add("oep.datasource.replica.username", POSTGRES::getUsername);
        registry.add("oep.datasource.replica.password", POSTGRES::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired AuthService authService;
    @Autowired EmailVerificationService emailVerification;
    @Autowired UserRepository users;
    @Autowired EmailVerificationTokenRepository evtRepo;
    @Autowired OutboxEventRepository outboxRepo;
    @Autowired JwtTokenService tokenService;

    @Test
    void selfRegistrationStartsPendingAndVerifiesViaOtp() {
        String email = "verify-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        long outboxBefore = outboxRepo.count();
        var reg = authService.register(new RegisterRequest(email, "StrongPass123!", "Verify Student", true));
        assertEquals("PENDING_VERIFICATION", reg.accountStatus());
        assertTrue(outboxRepo.count() > outboxBefore);
        assertTrue(outboxRepo.findAll().stream().anyMatch(o -> MessagingConstants.RK_EMAIL.equals(o.getEventType())));

        var loginErr = assertThrows(BusinessException.class,
                () -> authService.login(new LoginRequest(email, "StrongPass123!")));
        assertEquals(ErrorCode.EMAIL_NOT_VERIFIED, loginErr.getCode());

        // Resend twice within cooldown hits 429 TOO_MANY_ATTEMPTS
        authService.resendVerification(email);
        var rlErr = assertThrows(BusinessException.class, () -> authService.resendVerification(email));
        assertEquals(ErrorCode.TOO_MANY_ATTEMPTS, rlErr.getCode());

        // Set deterministic OTP hash directly on the latest token row and test 5x failure lockout
        var user = users.findByEmailIgnoreCase(email).orElseThrow();
        var activeTokens = evtRepo.findAll().stream()
                .filter(t -> t.getUser().getId().equals(user.getId()) && t.getUsedAt() == null)
                .toList();
        var latest = activeTokens.get(activeTokens.size() - 1);
        String rawToken = "link-" + UUID.randomUUID();
        latest.setOtpHash(tokenService.hashToken(user.getId() + ":" + VerificationPurpose.REGISTER_VERIFY + ":123456"));
        latest.setTokenHash(tokenService.hashToken(rawToken));
        evtRepo.save(latest);

        for (int i = 0; i < 5; i++) {
            var badOtp = assertThrows(BusinessException.class,
                    () -> authService.verifyEmail(new VerifyEmailRequest(email, "000000", null)));
            assertEquals(ErrorCode.INVALID_OTP, badOtp.getCode());
        }
        // Even correct OTP is now rejected because 5 failures invalidated the token
        var lockedErr = assertThrows(BusinessException.class,
                () -> authService.verifyEmail(new VerifyEmailRequest(email, "123456", null)));
        assertEquals(ErrorCode.INVALID_OTP, lockedErr.getCode());

        // Issue a fresh token directly and verify via URL token
        emailVerification.issueVerification(user, VerificationPurpose.REGISTER_VERIFY, false);
        var fresh = evtRepo.findAll().stream()
                .filter(t -> t.getUser().getId().equals(user.getId()) && t.getUsedAt() == null)
                .findFirst().orElseThrow();
        String newUrlToken = "url-" + UUID.randomUUID();
        fresh.setTokenHash(tokenService.hashToken(newUrlToken));
        evtRepo.save(fresh);

        var auth = authService.verifyEmail(new VerifyEmailRequest(null, null, newUrlToken));
        assertNotNull(auth.accessToken());

        var verified = users.findById(user.getId()).orElseThrow();
        assertEquals(AccountStatus.ACTIVE, verified.getAccountStatus());
        assertNotNull(verified.getEmailVerifiedAt());

        var loginOk = authService.login(new LoginRequest(email, "StrongPass123!"));
        assertNotNull(loginOk.accessToken());
        assertNotNull(users.findById(user.getId()).orElseThrow().getLastLoginAt());
    }

    @Test
    void dormantAccountBlocksLoginAndReactivatesViaOtp() {
        String email = "dormant-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        authService.register(new RegisterRequest(email, "StrongPass123!", "Dormant Student", true));
        var user = users.findByEmailIgnoreCase(email).orElseThrow();
        user.setAccountStatus(AccountStatus.DORMANT);
        user.setDormantAt(Instant.now());
        users.save(user);

        var err = assertThrows(BusinessException.class,
                () -> authService.login(new LoginRequest(email, "StrongPass123!")));
        assertEquals(ErrorCode.ACCOUNT_DORMANT, err.getCode());

        authService.requestDormantOtp(new DormantOtpRequest(email).email());
        var tokenRow = evtRepo.findAll().stream()
                .filter(t -> t.getUser().getId().equals(user.getId()) && t.getPurpose() == VerificationPurpose.DORMANT_REACTIVATE && t.getUsedAt() == null)
                .findFirst().orElseThrow();
        tokenRow.setOtpHash(tokenService.hashToken(user.getId() + ":" + VerificationPurpose.DORMANT_REACTIVATE + ":654321"));
        evtRepo.save(tokenRow);

        var reactivated = authService.reactivateDormant(new DormantReactivateRequest(email, "654321"));
        assertNotNull(reactivated.accessToken());
        var updated = users.findById(user.getId()).orElseThrow();
        assertEquals(AccountStatus.ACTIVE, updated.getAccountStatus());
        assertNull(updated.getDormantAt());
    }
}
