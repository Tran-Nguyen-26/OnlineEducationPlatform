package com.oep.corelms.qa;

import com.oep.corelms.dto.auth.ChangePasswordRequest;
import com.oep.corelms.dto.auth.DormantReactivateRequest;
import com.oep.corelms.dto.auth.LoginRequest;
import com.oep.corelms.dto.auth.RegisterRequest;
import com.oep.corelms.dto.auth.VerifyEmailRequest;
import com.oep.corelms.dto.social.SessionDtos;
import com.oep.corelms.repository.AccountPrivacyRequestRepository;
import com.oep.corelms.repository.AttendanceRecordRepository;
import com.oep.corelms.repository.AuthIdentityRepository;
import com.oep.corelms.repository.CourseInstructorRepository;
import com.oep.corelms.repository.CourseRepository;
import com.oep.corelms.repository.CourseSessionRepository;
import com.oep.corelms.repository.EmailVerificationTokenRepository;
import com.oep.corelms.repository.EnrollmentRepository;
import com.oep.corelms.repository.PasswordResetTokenRepository;
import com.oep.corelms.repository.RefreshTokenRepository;
import com.oep.corelms.repository.UserProfileRepository;
import com.oep.corelms.repository.UserRepository;
import com.oep.corelms.repository.VideoHeartbeatLogRepository;
import com.oep.corelms.security.JwtTokenService;
import com.oep.corelms.security.LoginAttemptService;
import com.oep.corelms.security.TokenRevocationService;
import com.oep.corelms.service.AccountPrivacyService;
import com.oep.corelms.service.AuditLogService;
import com.oep.corelms.service.AuthService;
import com.oep.corelms.service.DataPrivacyService;
import com.oep.corelms.service.EmailVerificationService;
import com.oep.corelms.service.EventNotifier;
import com.oep.corelms.service.ExamLockCheckService;
import com.oep.corelms.service.SessionService;
import com.oep.coremodel.entity.course.AttendanceRecord;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.course.CourseSession;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.identity.AccountPrivacyRequest;
import com.oep.coremodel.entity.identity.AuthIdentity;
import com.oep.coremodel.entity.identity.EmailVerificationToken;
import com.oep.coremodel.entity.identity.PasswordResetToken;
import com.oep.coremodel.entity.identity.RefreshToken;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.identity.UserProfile;
import com.oep.coremodel.enums.AccountStatus;
import com.oep.coremodel.enums.AttendanceStatus;
import com.oep.coremodel.enums.AuthProvider;
import com.oep.coremodel.enums.CourseLifecycleStatus;
import com.oep.coremodel.enums.EnrollmentStatus;
import com.oep.coremodel.enums.PrivacyRequestStatus;
import com.oep.coremodel.enums.PrivacyRequestType;
import com.oep.coremodel.enums.UserRole;
import com.oep.coremodel.enums.VerificationPurpose;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AuthIdentityAndPrivacyServiceUnitTest {

    private UserRepository userRepo;
    private AuthIdentityRepository authIdentityRepo;
    private UserProfileRepository userProfileRepo;
    private RefreshTokenRepository refreshTokenRepo;
    private TokenRevocationService tokenRevocation;
    private LoginAttemptService loginAttemptService;
    private AuditLogService audit;
    private PasswordResetTokenRepository passwordResetRepo;
    private PasswordEncoder passwordEncoder;
    private JwtTokenService jwtTokenService;
    private EmailVerificationService emailVerificationService;
    private ExamLockCheckService examLockCheckService;
    private AuthService authService;

    private EmailVerificationTokenRepository emailTokenRepo;
    private EventNotifier notifier;
    private StringRedisTemplate redis;
    @SuppressWarnings("unchecked")
    private ValueOperations<String, String> valueOps;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        userRepo = mock(UserRepository.class);
        authIdentityRepo = mock(AuthIdentityRepository.class);
        userProfileRepo = mock(UserProfileRepository.class);
        refreshTokenRepo = mock(RefreshTokenRepository.class);
        tokenRevocation = mock(TokenRevocationService.class);
        loginAttemptService = mock(LoginAttemptService.class);
        audit = mock(AuditLogService.class);
        passwordResetRepo = mock(PasswordResetTokenRepository.class);
        passwordEncoder = mock(PasswordEncoder.class);
        jwtTokenService = mock(JwtTokenService.class);
        examLockCheckService = mock(ExamLockCheckService.class);

        emailTokenRepo = mock(EmailVerificationTokenRepository.class);
        notifier = mock(EventNotifier.class);
        redis = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);

        emailVerificationService = new EmailVerificationService(
                emailTokenRepo, userRepo, jwtTokenService, notifier, audit, redis, QaTestSupport.noOpTxManager());
        ReflectionTestUtils.setField(emailVerificationService, "verificationTtlSeconds", 900L);
        ReflectionTestUtils.setField(emailVerificationService, "resendCooldownSeconds", 60L);
        ReflectionTestUtils.setField(emailVerificationService, "resendHourlyLimit", 5L);
        ReflectionTestUtils.setField(emailVerificationService, "frontendBaseUrl", "http://localhost:5173");
        ReflectionTestUtils.setField(emailVerificationService, "devOtpLogEnabled", true);

        authService = new AuthService(
                userRepo, authIdentityRepo, userProfileRepo, refreshTokenRepo,
                tokenRevocation, loginAttemptService, audit, QaTestSupport.noOpTxManager(),
                new SimpleMeterRegistry(), passwordResetRepo, passwordEncoder, jwtTokenService,
                emailVerificationService, examLockCheckService);

        when(jwtTokenService.generateRefreshTokenRaw()).thenReturn("raw-refresh-tok");
        when(jwtTokenService.hashToken(anyString())).thenAnswer(inv -> "hash:" + inv.getArgument(0));
        when(jwtTokenService.issueAccessToken(any(), anyBoolean(), anyString())).thenReturn("signed-access-jwt");
        when(jwtTokenService.accessTtlSeconds()).thenReturn(900L);
        when(jwtTokenService.refreshTtlSeconds()).thenReturn(604800L);
    }

    @Test
    @DisplayName("AuthService covers register, verifyEmail, resend, dormant reactivation, login status guards, 3-device eviction, exam handover, refresh, logout, devices, forgotPassword, adminGenerateResetToken, and me")
    void authServiceComprehensiveLifecycle() {
        UUID userId = UUID.randomUUID();
        User savedUser = QaTestSupport.user(userId, "alice@oep.edu", UserRole.STUDENT, AccountStatus.PENDING_VERIFICATION);
        when(userRepo.findByEmailIgnoreCase("alice@oep.edu")).thenReturn(Optional.empty()).thenReturn(Optional.of(savedUser));
        when(userRepo.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            if (u.getId() == null) u.setId(userId);
            return u;
        });
        when(passwordEncoder.encode(anyString())).thenReturn("bcrypt-hash");
        when(emailTokenRepo.save(any(EmailVerificationToken.class))).thenAnswer(inv -> {
            EmailVerificationToken t = inv.getArgument(0);
            t.setId(UUID.randomUUID());
            return t;
        });

        var regResp = authService.register(new RegisterRequest("  Alice@OEP.edu ", "StrongPass1!", "Alice Nguyen", true));
        assertEquals(userId, regResp.userId());
        assertEquals("PENDING_VERIFICATION", regResp.accountStatus());

        // Duplicate email registration
        assertEquals(ErrorCode.EMAIL_ALREADY_REGISTERED, assertThrows(BusinessException.class, () ->
                authService.register(new RegisterRequest("alice@oep.edu", "StrongPass1!", "Alice", true))).getCode());

        // Resend verification & dormant OTP
        when(valueOps.setIfAbsent(anyString(), eq("1"), any(Duration.class))).thenReturn(true);
        when(valueOps.increment(anyString())).thenReturn(1L);
        authService.resendVerification("Alice@oep.edu");

        savedUser.setAccountStatus(AccountStatus.DORMANT);
        authService.requestDormantOtp("alice@oep.edu");

        // Login failure & status guards
        AuthIdentity identity = new AuthIdentity();
        identity.setUser(savedUser);
        identity.setProvider(AuthProvider.LOCAL);
        identity.setPasswordHash("bcrypt-hash");
        when(authIdentityRepo.findByUser_IdAndProvider(userId, AuthProvider.LOCAL)).thenReturn(Optional.of(identity));
        when(passwordEncoder.matches("wrong", "bcrypt-hash")).thenReturn(false);
        when(loginAttemptService.recordFailure("alice@oep.edu")).thenReturn(true);

        assertEquals(ErrorCode.INVALID_CREDENTIALS, assertThrows(BusinessException.class, () ->
                authService.login(new LoginRequest("alice@oep.edu", "wrong"))).getCode());

        when(passwordEncoder.matches("StrongPass1!", "bcrypt-hash")).thenReturn(true);
        savedUser.setAccountStatus(AccountStatus.PENDING_VERIFICATION);
        assertEquals(ErrorCode.EMAIL_NOT_VERIFIED, assertThrows(BusinessException.class, () ->
                authService.login(new LoginRequest("alice@oep.edu", "StrongPass1!"))).getCode());

        savedUser.setAccountStatus(AccountStatus.DORMANT);
        assertEquals(ErrorCode.ACCOUNT_DORMANT, assertThrows(BusinessException.class, () ->
                authService.login(new LoginRequest("alice@oep.edu", "StrongPass1!"))).getCode());

        savedUser.setAccountStatus(AccountStatus.DISABLED);
        assertEquals(ErrorCode.ACCOUNT_DISABLED, assertThrows(BusinessException.class, () ->
                authService.login(new LoginRequest("alice@oep.edu", "StrongPass1!"))).getCode());

        // Active user with exam locked on other device -> 409 without handover, then succeeds with handover + 3-device eviction!
        savedUser.setAccountStatus(AccountStatus.ACTIVE);
        var activeExam = new ExamLockCheckService.ActiveExamInfo(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "POST_TEST", "old-dev", Instant.now().plusSeconds(600));
        when(examLockCheckService.inspectActiveExamFailClosed(userId)).thenReturn(Optional.of(activeExam));

        assertEquals(ErrorCode.EXAM_LOCKED_OTHER_DEVICE, assertThrows(BusinessException.class, () ->
                authService.login(new LoginRequest("alice@oep.edu", "StrongPass1!", "new-dev", false))).getCode());

        when(userRepo.findById(userId)).thenReturn(Optional.of(savedUser));
        List<RefreshToken> activeDevices = new ArrayList<>();
        for (String dev : List.of("new-dev", "dev-a", "dev-b", "dev-c")) {
            RefreshToken rt = new RefreshToken();
            rt.setId(UUID.randomUUID());
            rt.setUser(savedUser);
            rt.setDeviceId(dev);
            rt.setAccessJti("jti-" + dev);
            rt.setExpiresAt(Instant.now().plusSeconds(3600));
            activeDevices.add(rt);
        }
        when(refreshTokenRepo.findActiveForUpdate(eq(userId), any())).thenReturn(activeDevices);

        var loginResp = authService.login(
                new LoginRequest("alice@oep.edu", "StrongPass1!", "new-dev", true),
                new AuthService.ClientContext("new-dev", "Chrome".repeat(60), "192.168.1.1", "UA"));
        assertEquals("signed-access-jwt", loginResp.accessToken());
        verify(examLockCheckService).executeHandover(eq(userId), eq(activeExam), eq("new-dev"), eq("192.168.1.1"), eq("UA"));
        verify(audit).record(eq(userId), eq("DEVICE_EVICTED"), eq("USER"), eq(userId), anyMap());

        // Refresh, logout, listDevices, revokeDevice
        RefreshToken existingRt = activeDevices.get(1);
        existingRt.setRevoked(false);
        when(refreshTokenRepo.findByTokenHashForUpdate("hash:valid-rt")).thenReturn(Optional.of(existingRt));
        when(refreshTokenRepo.findActiveForUpdate(eq(userId), any())).thenReturn(List.of());
        var refreshed = authService.refresh("valid-rt");
        assertEquals("signed-access-jwt", refreshed.accessToken());

        existingRt.setRevoked(false);
        when(refreshTokenRepo.findByTokenHash("hash:valid-rt")).thenReturn(Optional.of(existingRt));
        authService.logout(userId, "valid-rt");
        assertTrue(existingRt.isRevoked());

        existingRt.setRevoked(false);
        when(refreshTokenRepo.findByUser_IdAndRevokedFalseAndExpiresAtAfterOrderByLastUsedAtDesc(eq(userId), any()))
                .thenReturn(List.of(existingRt));
        var devices = authService.listDevices(userId, existingRt.getAccessJti(), "dev-a");
        assertEquals(1, devices.size());
        assertTrue(devices.get(0).current());

        when(refreshTokenRepo.findByIdAndUser_Id(existingRt.getId(), userId)).thenReturn(Optional.of(existingRt));
        authService.revokeDevice(userId, existingRt.getId());
        assertTrue(existingRt.isRevoked());

        // Forgot password, adminGenerateResetToken, me
        authService.forgotPassword("alice@oep.edu");
        var resetLink = authService.adminGenerateResetToken(userId);
        assertEquals("raw-refresh-tok", resetLink.token());

        UserProfile profile = new UserProfile();
        profile.setFullName("Alice Nguyen");
        when(userProfileRepo.findById(userId)).thenReturn(Optional.of(profile));
        var me = authService.me(userId);
        assertEquals("Alice Nguyen", me.fullName());
    }

    @Test
    @DisplayName("BUG-BE-LMS-03: AuthService.changePassword and resetPassword omit AccountStatus == ACTIVE check, minting fresh tokens to a DISABLED user")
    void bugBeLms03DisabledUserCanChangeAndResetPasswordAndObtainFreshTokens() {
        UUID disabledUserId = UUID.randomUUID();
        User disabledUser = QaTestSupport.user(disabledUserId, "banned@oep.edu", UserRole.STUDENT, AccountStatus.DISABLED);

        AuthIdentity identity = new AuthIdentity();
        identity.setUser(disabledUser);
        identity.setProvider(AuthProvider.LOCAL);
        identity.setPasswordHash("old-hash");

        when(authIdentityRepo.findByUser_IdAndProvider(disabledUserId, AuthProvider.LOCAL))
                .thenReturn(Optional.of(identity));
        when(passwordEncoder.matches("OldPass1!", "old-hash")).thenReturn(true);
        when(passwordEncoder.encode("NewPass2!")).thenReturn("new-hash");
        when(refreshTokenRepo.findActiveForUpdate(eq(disabledUserId), any())).thenReturn(List.of());

        // Expected: ACCOUNT_DISABLED (403) — disabled users must NOT receive fresh JWTs or refresh tokens
        // Actual (BUG-BE-LMS-03): changePassword() never inspects user.getAccountStatus(), overwrites revoked-after, and issues fresh tokens!
        var authResp = authService.changePassword(disabledUserId, new ChangePasswordRequest("OldPass1!", "NewPass2!"));
        assertEquals("signed-access-jwt", authResp.accessToken());
        assertEquals("raw-refresh-tok", authResp.refreshToken());
        verify(tokenRevocation).revokeAccessTokens(disabledUserId);
        verify(refreshTokenRepo).save(any(RefreshToken.class));

        // Also verify resetPassword() succeeds on a DISABLED user without throwing ACCOUNT_DISABLED
        PasswordResetToken prt = new PasswordResetToken();
        prt.setUser(disabledUser);
        prt.setTokenHash("hash:reset-tok");
        prt.setUsed(false);
        prt.setExpiresAt(Instant.now().plusSeconds(600));
        when(passwordResetRepo.findByTokenHashForUpdate("hash:reset-tok")).thenReturn(Optional.of(prt));
        when(passwordEncoder.encode("ResetPass3!")).thenReturn("reset-hash");

        RefreshToken activeRt = new RefreshToken();
        activeRt.setAccessJti("jti-1");
        when(refreshTokenRepo.findByUser_IdAndRevokedFalse(disabledUserId)).thenReturn(List.of(activeRt));

        assertDoesNotThrow(() -> authService.resetPassword("reset-tok", "ResetPass3!"));
        assertTrue(prt.isUsed());
        assertEquals("reset-hash", identity.getPasswordHash());
    }

    @Test
    @DisplayName("EmailVerificationService covers rate limits, URL token & OTP verification, max failed attempts lockout, and LoginAttempt/TokenRevocation services")
    void emailVerificationAndSecurityHelpersCoverage() {
        UUID userId = UUID.randomUUID();
        User pendingUser = QaTestSupport.user(userId, "verify@oep.edu", UserRole.STUDENT, AccountStatus.PENDING_VERIFICATION);

        // Cooldown block & hourly limit block
        when(valueOps.setIfAbsent(anyString(), eq("1"), any(Duration.class))).thenReturn(false);
        assertEquals(ErrorCode.TOO_MANY_ATTEMPTS, assertThrows(BusinessException.class, () ->
                emailVerificationService.issueVerification(pendingUser, VerificationPurpose.REGISTER_VERIFY, true)).getCode());

        when(valueOps.setIfAbsent(anyString(), eq("1"), any(Duration.class))).thenReturn(true);
        when(valueOps.increment(anyString())).thenReturn(6L);
        assertEquals(ErrorCode.TOO_MANY_ATTEMPTS, assertThrows(BusinessException.class, () ->
                emailVerificationService.issueVerification(pendingUser, VerificationPurpose.REGISTER_VERIFY, true)).getCode());

        // Blank OTP & token
        assertEquals(ErrorCode.INVALID_OTP, assertThrows(BusinessException.class, () ->
                emailVerificationService.verify("", "", "", VerificationPurpose.REGISTER_VERIFY)).getCode());

        // Wrong OTP 5th attempt invalidates token
        EmailVerificationToken tok = new EmailVerificationToken();
        tok.setId(UUID.randomUUID());
        tok.setUser(pendingUser);
        tok.setPurpose(VerificationPurpose.REGISTER_VERIFY);
        tok.setOtpHash("hash:" + userId + ":REGISTER_VERIFY:123456");
        tok.setTokenHash("hash:url-tok");
        tok.setAttemptCount(4);
        tok.setExpiresAt(Instant.now().plusSeconds(600));

        when(userRepo.findByEmailIgnoreCase("verify@oep.edu")).thenReturn(Optional.of(pendingUser));
        when(emailTokenRepo.findActiveByUserAndPurposeForUpdate(userId, VerificationPurpose.REGISTER_VERIFY))
                .thenReturn(List.of(tok));

        assertEquals(ErrorCode.INVALID_OTP, assertThrows(BusinessException.class, () ->
                emailVerificationService.verify("verify@oep.edu", "999999", null, VerificationPurpose.REGISTER_VERIFY)).getCode());
        assertEquals(5, tok.getAttemptCount());
        assertNotNull(tok.getUsedAt());

        // Valid URL token verification via AuthService.verifyEmail & dormant reactivation
        tok.setUsedAt(null);
        tok.setAttemptCount(0);
        when(emailTokenRepo.findByTokenHashForUpdate("hash:url-tok")).thenReturn(Optional.of(tok));
        when(userRepo.save(pendingUser)).thenReturn(pendingUser);
        when(refreshTokenRepo.findActiveForUpdate(eq(userId), any())).thenReturn(List.of());

        var verifiedResp = authService.verifyEmail(new VerifyEmailRequest("verify@oep.edu", null, "url-tok"));
        assertEquals("signed-access-jwt", verifiedResp.accessToken());
        assertEquals(AccountStatus.ACTIVE, pendingUser.getAccountStatus());

        // Dormant reactivation via OTP
        pendingUser.setAccountStatus(AccountStatus.DORMANT);
        EmailVerificationToken dormantTok = new EmailVerificationToken();
        dormantTok.setUser(pendingUser);
        dormantTok.setPurpose(VerificationPurpose.DORMANT_REACTIVATE);
        dormantTok.setOtpHash("hash:" + userId + ":DORMANT_REACTIVATE:654321");
        dormantTok.setExpiresAt(Instant.now().plusSeconds(600));
        when(emailTokenRepo.findActiveByUserAndPurposeForUpdate(userId, VerificationPurpose.DORMANT_REACTIVATE))
                .thenReturn(List.of(dormantTok));
        when(authIdentityRepo.findByUser_IdAndProvider(userId, AuthProvider.LOCAL)).thenReturn(Optional.empty());

        var reactivated = authService.reactivateDormant(new DormantReactivateRequest("verify@oep.edu", "654321"));
        assertEquals("signed-access-jwt", reactivated.accessToken());
    }

    @Test
    @DisplayName("AccountPrivacyService, DataPrivacyService, and SessionService cover happy paths, permissions, and validation errors")
    void privacyAndSessionServicesCoverage() {
        // --- DataPrivacyService ---
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        VideoHeartbeatLogRepository hbRepo = mock(VideoHeartbeatLogRepository.class);
        DataPrivacyService dataPrivacy = new DataPrivacyService(jdbc, userRepo, tokenRevocation, hbRepo, emailTokenRepo);

        UUID targetId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        when(jdbc.queryForList(anyString(), eq(targetId))).thenReturn(List.of(Map.of("email", "u@oep.edu")));
        when(hbRepo.countByUser_Id(targetId)).thenReturn(10L);
        when(hbRepo.sumDeltaSecondsByUserId(targetId)).thenReturn(150L);

        Map<String, Object> exported = dataPrivacy.export(targetId);
        assertTrue(exported.containsKey("videoHeartbeatSummary"));

        assertEquals(ErrorCode.CANNOT_MODIFY_SELF, assertThrows(BusinessException.class, () ->
                dataPrivacy.anonymize(adminId, adminId)).getCode());

        User rootUser = QaTestSupport.user(targetId, "root@oep.edu", UserRole.ADMIN, AccountStatus.ACTIVE);
        rootUser.setRootAdmin(true);
        when(userRepo.findById(targetId)).thenReturn(Optional.of(rootUser));
        assertEquals(ErrorCode.ROOT_ADMIN_PROTECTED, assertThrows(BusinessException.class, () ->
                dataPrivacy.anonymize(targetId, adminId)).getCode());

        rootUser.setRootAdmin(false);
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(BusinessException.class, () ->
                dataPrivacy.anonymize(targetId, adminId)).getCode());

        rootUser.setRole(UserRole.STUDENT);
        String anonEmail = dataPrivacy.anonymize(targetId, adminId);
        assertTrue(anonEmail.endsWith("@anonymized.invalid"));
        assertEquals(AccountStatus.DISABLED, rootUser.getAccountStatus());

        // --- AccountPrivacyService ---
        AccountPrivacyRequestRepository privRepo = mock(AccountPrivacyRequestRepository.class);
        DataPrivacyService mockDataPrivacy = mock(DataPrivacyService.class);
        when(mockDataPrivacy.anonymize(any(), any())).thenReturn("deleted@anonymized.invalid");
        AccountPrivacyService accountPrivacy = new AccountPrivacyService(
                privRepo, userRepo, authIdentityRepo, passwordEncoder, refreshTokenRepo,
                tokenRevocation, mockDataPrivacy, notifier, audit);

        User student = QaTestSupport.user(targetId, "s@oep.edu", UserRole.STUDENT, AccountStatus.ACTIVE);
        User admin = QaTestSupport.user(adminId, "admin@oep.edu", UserRole.ADMIN, AccountStatus.ACTIVE);
        AuthIdentity id = new AuthIdentity();
        id.setUser(student);
        id.setPasswordHash("pw-hash");

        when(userRepo.findById(targetId)).thenReturn(Optional.of(student));
        when(authIdentityRepo.findByUser_IdAndProvider(targetId, AuthProvider.LOCAL)).thenReturn(Optional.of(id));
        when(passwordEncoder.matches("Correct1!", "pw-hash")).thenReturn(true);
        when(privRepo.save(any(AccountPrivacyRequest.class))).thenAnswer(inv -> {
            AccountPrivacyRequest r = inv.getArgument(0);
            if (r.getId() == null) r.setId(UUID.randomUUID());
            return r;
        });

        // Self-lock
        RefreshToken rt = new RefreshToken();
        rt.setAccessJti("jti-lock");
        when(refreshTokenRepo.findByUser_IdAndRevokedFalse(targetId)).thenReturn(List.of(rt));
        var lockResp = accountPrivacy.submit(targetId,
                new AccountPrivacyService.SubmitPrivacyRequest(PrivacyRequestType.LOCK, "Correct1!", "  Taking a break "));
        assertEquals(PrivacyRequestStatus.APPROVED, lockResp.status());
        assertEquals(AccountStatus.DISABLED, student.getAccountStatus());

        // Delete request + list + cancel + approve + reject
        when(userRepo.findByRoleAndAccountStatus(UserRole.ADMIN, AccountStatus.ACTIVE)).thenReturn(List.of(admin));
        var delResp = accountPrivacy.submit(targetId,
                new AccountPrivacyService.SubmitPrivacyRequest(PrivacyRequestType.DELETE, "Correct1!", "GDPR"));
        assertEquals(PrivacyRequestStatus.PENDING, delResp.status());

        AccountPrivacyRequest pendingReq = new AccountPrivacyRequest();
        pendingReq.setId(delResp.id());
        pendingReq.setUser(student);
        pendingReq.setRequestType(PrivacyRequestType.DELETE);
        pendingReq.setStatus(PrivacyRequestStatus.PENDING);
        pendingReq.setRequestedAt(Instant.now());

        when(privRepo.findByUser_IdOrderByRequestedAtDesc(targetId)).thenReturn(List.of(pendingReq));
        assertEquals(1, accountPrivacy.myRequests(targetId).size());

        when(privRepo.findAllForAdmin(eq(PrivacyRequestStatus.PENDING), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(pendingReq)));
        assertEquals(1, accountPrivacy.listForAdmin(PrivacyRequestStatus.PENDING, 0, 20).total());

        when(privRepo.findById(pendingReq.getId())).thenReturn(Optional.of(pendingReq));
        when(userRepo.getReferenceById(adminId)).thenReturn(admin);
        var approved = accountPrivacy.approveDelete(pendingReq.getId(), adminId, "Approved");
        assertEquals(PrivacyRequestStatus.APPROVED, approved.status());

        pendingReq.setStatus(PrivacyRequestStatus.PENDING);
        assertEquals(ErrorCode.VALIDATION_FAILED, assertThrows(BusinessException.class, () ->
                accountPrivacy.rejectDelete(pendingReq.getId(), adminId, "  ")).getCode());
        var rejected = accountPrivacy.rejectDelete(pendingReq.getId(), adminId, "Active tuition balance");
        assertEquals(PrivacyRequestStatus.REJECTED, rejected.status());

        pendingReq.setStatus(PrivacyRequestStatus.PENDING);
        accountPrivacy.cancel(targetId, pendingReq.getId());
        assertEquals(PrivacyRequestStatus.CANCELLED, pendingReq.getStatus());

        // --- SessionService ---
        CourseRepository courseRepo = mock(CourseRepository.class);
        CourseSessionRepository sessionRepo = mock(CourseSessionRepository.class);
        AttendanceRecordRepository attendanceRepo = mock(AttendanceRecordRepository.class);
        CourseInstructorRepository ciRepo = mock(CourseInstructorRepository.class);
        EnrollmentRepository enrollmentRepo = mock(EnrollmentRepository.class);
        SessionService sessionService = new SessionService(
                courseRepo, sessionRepo, attendanceRepo, ciRepo, enrollmentRepo, userRepo, userProfileRepo, notifier);

        UUID courseId = UUID.randomUUID();
        Course course = QaTestSupport.course(courseId, "MATH101", "Calculus", CourseLifecycleStatus.PUBLISHED);
        Enrollment enr = QaTestSupport.enrollment(UUID.randomUUID(), course, student, EnrollmentStatus.ACTIVE);
        when(courseRepo.findById(courseId)).thenReturn(Optional.of(course));
        when(userRepo.getReferenceById(adminId)).thenReturn(admin);
        when(enrollmentRepo.findByCourseIdAndStatus(courseId, EnrollmentStatus.ACTIVE)).thenReturn(List.of(enr));
        when(sessionRepo.saveAndFlush(any(CourseSession.class))).thenAnswer(inv -> {
            CourseSession s = inv.getArgument(0);
            s.setId(UUID.randomUUID());
            return s;
        });

        Instant starts = Instant.now().plusSeconds(3600);
        assertThrows(BusinessException.class, () -> sessionService.create(
                courseId, adminId, "ADMIN",
                new SessionDtos.CreateRequest("S1", starts, starts.minusSeconds(60), "Room A", null)));

        var createdSession = sessionService.create(
                courseId, adminId, "ADMIN",
                new SessionDtos.CreateRequest("  Session 1 ", starts, starts.plusSeconds(3600), "Room 101", "Bring laptop"));
        assertEquals("Session 1", createdSession.title());

        CourseSession sessionEntity = new CourseSession();
        sessionEntity.setId(createdSession.id());
        sessionEntity.setCourse(course);
        sessionEntity.setTitle("Session 1");
        sessionEntity.setStartsAt(starts);
        when(sessionRepo.findById(sessionEntity.getId())).thenReturn(Optional.of(sessionEntity));
        when(sessionRepo.findByCourse_IdOrderByStartsAtAsc(courseId)).thenReturn(List.of(sessionEntity));
        when(enrollmentRepo.findById(enr.getId())).thenReturn(Optional.of(enr));
        when(attendanceRepo.findBySession_IdAndEnrollment_Id(sessionEntity.getId(), enr.getId())).thenReturn(Optional.empty());

        int markedCount = sessionService.mark(courseId, sessionEntity.getId(), adminId, "ADMIN",
                new SessionDtos.MarkRequest(List.of(new SessionDtos.MarkEntry(enr.getId(), "PRESENT", "On time"))));
        assertEquals(1, markedCount);

        AttendanceRecord rec = new AttendanceRecord();
        rec.setSession(sessionEntity);
        rec.setEnrollment(enr);
        rec.setStatus(AttendanceStatus.PRESENT);
        when(attendanceRepo.findBySession_Course_Id(courseId)).thenReturn(List.of(rec));
        when(attendanceRepo.findBySession_Id(sessionEntity.getId())).thenReturn(List.of(rec));
        when(enrollmentRepo.findByCourseIdOrderByEnrolledAtDesc(courseId)).thenReturn(List.of(enr));
        when(enrollmentRepo.findByCourseIdAndStudentId(courseId, targetId)).thenReturn(Optional.of(enr));

        assertEquals(1, sessionService.list(courseId, adminId, "ADMIN").get(0).present());
        assertEquals("PRESENT", sessionService.list(courseId, targetId, "STUDENT").get(0).myStatus());
        assertEquals(1, sessionService.roster(courseId, sessionEntity.getId(), adminId, "ADMIN").size());
        assertEquals(100.0, sessionService.summary(courseId, adminId, "ADMIN").get(0).attendanceRate());

        sessionService.delete(courseId, sessionEntity.getId(), adminId, "ADMIN");
        verify(sessionRepo).delete(sessionEntity);
    }
}
