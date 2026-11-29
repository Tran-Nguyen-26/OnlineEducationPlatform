package com.oep.corelms;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.oep.corelms.config.MinioBucketInitializer;
import com.oep.corelms.dto.admin.CreateCourseRequest;
import com.oep.corelms.dto.admin.CreateLessonContentRequest;
import com.oep.corelms.dto.admin.CreateLessonRequest;
import com.oep.corelms.dto.admin.CreateModuleRequest;
import com.oep.corelms.dto.admin.CreateStudentRequest;
import com.oep.corelms.dto.auth.LoginRequest;
import com.oep.corelms.repository.*;
import com.oep.corelms.security.JwtTokenService;
import com.oep.corelms.security.TokenRevocationService;
import com.oep.corelms.service.*;
import com.oep.corelms.service.AuthService.ClientContext;
import com.oep.corelms.service.StreamHeartbeatService.HeartbeatRequest;
import com.oep.coremodel.entity.course.Subject;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.entity.registration.CourseInviteCode;
import com.oep.coremodel.enums.*;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SpringBootTest(properties = {
        "oep.storage.endpoint=http://localhost:9000",
        "oep.storage.access-key=oep",
        "oep.storage.secret-key=oep_secret",
        "oep.storage.bucket=oep-content",
        "spring.rabbitmq.listener.simple.auto-startup=false",
        "oep.ai-tutor.enabled=true",
        "oep.ai-tutor.base-url=http://localhost:8000",
        "oep.ai-tutor.service-jwt-secret=test-ai-tutor-secret-key-minimum-32-bytes-long"
})
@Testcontainers(disabledWithoutDocker = true)
class Wave1DeviceStreamExamLockTest {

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
    @Autowired AdminUserService adminUserService;
    @Autowired AdminCourseService courseService;
    @Autowired AdminModuleService moduleService;
    @Autowired AdminLessonService lessonService;
    @Autowired AdminLessonContentService contentService;
    @Autowired StreamHeartbeatService streamHeartbeat;
    @Autowired ExamLockCheckService examLockCheck;
    @Autowired AiTutorAccessPolicy aiTutorPolicy;
    @Autowired UserRepository users;
    @Autowired RefreshTokenRepository refreshTokens;
    @Autowired VideoHeartbeatLogRepository heartbeatLogs;
    @Autowired SubjectRepository subjects;
    @Autowired CourseRepository courses;
    @Autowired CourseInviteCodeRepository inviteCodes;
    @Autowired EnrollmentRepository enrollments;
    @Autowired QuizRepository quizzes;
    @Autowired QuizAttemptRepository quizAttempts;
    @Autowired StringRedisTemplate redis;
    @Autowired ObjectMapper mapper;
    @Autowired AuditLogService auditLogService;
    @Autowired TokenRevocationService tokenRevocation;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder passwordEncoder;

    private UUID createVerifiedStudent(String email, String tempPwdOut[]) {
        UUID adminId = users.findAll().stream().filter(u -> u.getRole() == UserRole.ADMIN).findFirst().orElseThrow().getId();
        var res = adminUserService.createStudent(new CreateStudentRequest(email, "Test Student"));
        tempPwdOut[0] = res.temporaryPassword();
        return res.userId();
    }

    @Test
    void enforcesThreeDeviceLimitAndImmediateJtiRevocation() {
        String email = "dev3-" + UUID.randomUUID().toString().substring(0, 8) + "@oep.local";
        String[] pwd = new String[1];
        UUID userId = createVerifiedStudent(email, pwd);

        for (int i = 1; i <= 4; i++) {
            authService.login(
                    new LoginRequest(email, pwd[0]),
                    new ClientContext("dev-" + i, "Browser-" + i, "10.0.0." + i, "UA-" + i));
        }

        var activeDevices = authService.listDevices(userId, null, "dev-4");
        assertEquals(3, activeDevices.size());
        assertFalse(activeDevices.stream().anyMatch(d -> "dev-1".equals(d.deviceId())));
        assertTrue(activeDevices.stream().anyMatch(d -> "dev-4".equals(d.deviceId()) && d.current()));

        var allTokens = refreshTokens.findAll().stream().filter(rt -> rt.getUser().getId().equals(userId)).toList();
        var evictedD1 = allTokens.stream().filter(rt -> "dev-1".equals(rt.getDeviceId())).findFirst().orElseThrow();
        assertTrue(evictedD1.isRevoked());
        assertEquals("1", redis.opsForValue().get(TokenRevocationService.JTI_KEY_PREFIX + evictedD1.getAccessJti()));

        // Remote sign-out dev-2
        UUID dev2TokenId = activeDevices.stream().filter(d -> "dev-2".equals(d.deviceId())).findFirst().orElseThrow().id();
        authService.revokeDevice(userId, dev2TokenId);
        assertEquals(2, authService.listDevices(userId, null, "dev-4").size());
    }

    @Test
    void enforcesSingleActiveStreamLastWinsAndRecordsHeartbeats() {
        UUID adminId = users.findAll().stream().filter(u -> u.getRole() == UserRole.ADMIN).findFirst().orElseThrow().getId();
        String email = "stream-" + UUID.randomUUID().toString().substring(0, 8) + "@oep.local";
        String[] pwd = new String[1];
        UUID studentId = createVerifiedStudent(email, pwd);

        Subject sub = new Subject();
        sub.setName("StreamSub-" + UUID.randomUUID());
        sub = subjects.save(sub);
        var c = courseService.create(adminId, new CreateCourseRequest(
                sub.getId(), "Stream Course", "D", null, null, null, LearningMode.FREE_NAVIGATION, BigDecimal.ZERO, 50, 70));
        var m = moduleService.create(c.id(), new CreateModuleRequest("M1", "D", 0));
        var l = lessonService.create(m.id(), new CreateLessonRequest("L1", "D", 0, true));
        var lc = contentService.create(l.id(), adminId, new CreateLessonContentRequest(
                ContentType.TEXT, "Lesson Text", 0, "Body", null));
        courseService.updateStatus(c.id(), CourseLifecycleStatus.PUBLISHED);

        var courseEntity = courses.getReferenceById(c.id());
        var ic = new CourseInviteCode();
        ic.setCourse(courseEntity);
        ic.setCode("STR-" + UUID.randomUUID().toString().substring(0, 6));
        ic.setCreatedBy(users.getReferenceById(adminId));
        ic = inviteCodes.save(ic);
        Enrollment en = new Enrollment();
        en.setCourse(courseEntity);
        en.setStudent(users.getReferenceById(studentId));
        en.setInviteCode(ic);
        en.setStatus(EnrollmentStatus.ACTIVE);
        enrollments.save(en);

        // Session 1 starts playback
        var r1 = streamHeartbeat.recordHeartbeat(studentId, "STUDENT",
                new HeartbeatRequest(l.id(), lc.id(), "dev-1", "sess-1", 10, 10, true), "dev-1");
        assertTrue(r1.active());

        // Session 2 takes over (Last-wins)
        var r2 = streamHeartbeat.recordHeartbeat(studentId, "STUDENT",
                new HeartbeatRequest(l.id(), lc.id(), "dev-2", "sess-2", 0, 5, true), "dev-2");
        assertTrue(r2.active());

        // Session 1 next periodic heartbeat receives 409 STREAM_TAKEN_OVER
        var ex = assertThrows(BusinessException.class, () -> streamHeartbeat.recordHeartbeat(studentId, "STUDENT",
                new HeartbeatRequest(l.id(), lc.id(), "dev-1", "sess-1", 40, 30, false), "dev-1"));
        assertEquals(ErrorCode.STREAM_TAKEN_OVER, ex.getCode());

        assertEquals(15L, heartbeatLogs.sumDeltaSecondsByUserId(studentId));
    }

    @Test
    void enforcesExamLockHandoverCrossCourseAiLockAndFailClosedFallback() throws Exception {
        UUID adminId = users.findAll().stream().filter(u -> u.getRole() == UserRole.ADMIN).findFirst().orElseThrow().getId();
        String email = "exlock-" + UUID.randomUUID().toString().substring(0, 8) + "@oep.local";
        String[] pwd = new String[1];
        UUID studentId = createVerifiedStudent(email, pwd);

        Subject sub = new Subject();
        sub.setName("LockSub-" + UUID.randomUUID());
        sub = subjects.save(sub);
        var courseA = courseService.create(adminId, new CreateCourseRequest(
                sub.getId(), "Course A", "D", null, null, null, LearningMode.FREE_NAVIGATION, BigDecimal.ZERO, 50, 70));
        var courseB = courseService.create(adminId, new CreateCourseRequest(
                sub.getId(), "Course B", "D", null, null, null, LearningMode.FREE_NAVIGATION, BigDecimal.ZERO, 50, 70));
        var mA = moduleService.create(courseA.id(), new CreateModuleRequest("MA", "D", 0));
        var lA = lessonService.create(mA.id(), new CreateLessonRequest("LA", "D", 0, true));
        contentService.create(lA.id(), adminId, new CreateLessonContentRequest(ContentType.TEXT, "Doc A", 0, "Body A", null));
        var mB = moduleService.create(courseB.id(), new CreateModuleRequest("MB", "D", 0));
        var lB = lessonService.create(mB.id(), new CreateLessonRequest("LB", "D", 0, true));
        contentService.create(lB.id(), adminId, new CreateLessonContentRequest(ContentType.TEXT, "Doc B", 0, "Body B", null));
        courseService.updateStatus(courseA.id(), CourseLifecycleStatus.PUBLISHED);
        courseService.updateStatus(courseB.id(), CourseLifecycleStatus.PUBLISHED);

        // Enroll student in Course B to test cross-course AI lock
        var cb = courses.getReferenceById(courseB.id());
        var icB = new CourseInviteCode();
        icB.setCourse(cb);
        icB.setCode("LCKB-" + UUID.randomUUID().toString().substring(0, 6));
        icB.setCreatedBy(users.getReferenceById(adminId));
        icB = inviteCodes.save(icB);
        Enrollment enB = new Enrollment();
        enB.setCourse(cb);
        enB.setStudent(users.getReferenceById(studentId));
        enB.setInviteCode(icB);
        enB.setStatus(EnrollmentStatus.ACTIVE);
        enrollments.save(enB);

        // Simulate active_exam in Course A on dev-1
        UUID attemptId = UUID.randomUUID();
        UUID quizId = UUID.randomUUID();
        var lockPayload = new ExamLockCheckService.ActiveExamInfo(
                attemptId, quizId, courseA.id(), "TIMED_QUIZ", "dev-1", Instant.now().plusSeconds(600));
        redis.opsForValue().set(ExamLockCheckService.KEY_PREFIX + studentId,
                mapper.writeValueAsString(lockPayload), Duration.ofSeconds(600));

        // 1. Cross-course AI access in Course B is blocked by active_exam in Course A
        var aiErr = assertThrows(BusinessException.class,
                () -> aiTutorPolicy.requireCourseAccess(studentId, "STUDENT", courseB.id()));
        assertEquals(ErrorCode.QUIZ_LOCKED, aiErr.getCode());

        // 2. Login on dev-2 without confirmExamHandover -> 409 EXAM_LOCKED_OTHER_DEVICE
        var loginBlocked = assertThrows(BusinessException.class,
                () -> authService.login(new LoginRequest(email, pwd[0], "dev-2", false),
                        new ClientContext("dev-2", "Phone", "203.0.113.10", "MobileSafari")));
        assertEquals(ErrorCode.EXAM_LOCKED_OTHER_DEVICE, loginBlocked.getCode());

        // 3. Login on dev-2 WITH confirmExamHandover=true succeeds & logs DEVICE_HANDOVER
        var loginOk = authService.login(new LoginRequest(email, pwd[0], "dev-2", true),
                new ClientContext("dev-2", "Phone", "203.0.113.10", "MobileSafari"));
        assertNotNull(loginOk.accessToken());

        String handoverMeta = jdbc.queryForObject(
                "select metadata::text from audit_logs where actor_id = ? and action = 'DEVICE_HANDOVER' order by created_at desc limit 1",
                String.class, studentId);
        assertNotNull(handoverMeta);
        assertTrue(handoverMeta.contains("203.0.113.10"));
        assertTrue(handoverMeta.contains("MobileSafari"));
        assertTrue(handoverMeta.contains("dev-1"));
        assertTrue(handoverMeta.contains("dev-2"));

        // 4. Fail-Closed test when Redis throws exception: falls back to DS-01 primary (and throws 503 if DB also fails)
        StringRedisTemplate brokenRedis = mock(StringRedisTemplate.class);
        when(brokenRedis.opsForValue()).thenThrow(new RuntimeException("Redis down"));
        QuizAttemptRepository brokenRepo = mock(QuizAttemptRepository.class);
        when(brokenRepo.findActiveTimedAttempts(studentId)).thenThrow(new RuntimeException("DB down"));
        var failClosedSvc = new ExamLockCheckService(brokenRedis, mapper, brokenRepo, refreshTokens, tokenRevocation, auditLogService);
        var unavailable = assertThrows(BusinessException.class, () -> failClosedSvc.inspectActiveExamFailClosed(studentId));
        assertEquals(ErrorCode.EXAM_LOCK_UNAVAILABLE, unavailable.getCode());
    }
}
