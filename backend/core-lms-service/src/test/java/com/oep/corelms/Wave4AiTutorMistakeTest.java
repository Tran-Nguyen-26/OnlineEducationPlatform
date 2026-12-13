package com.oep.corelms;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.oep.corelms.config.MinioBucketInitializer;
import com.oep.corelms.dto.admin.AddQuestionRequest;
import com.oep.corelms.dto.admin.CreateCourseRequest;
import com.oep.corelms.dto.admin.CreateLearningOutcomeRequest;
import com.oep.corelms.dto.admin.CreateLessonContentRequest;
import com.oep.corelms.dto.admin.CreateLessonRequest;
import com.oep.corelms.dto.admin.CreateModuleRequest;
import com.oep.corelms.dto.admin.CreateQuizRequest;
import com.oep.corelms.dto.admin.CreateStudentRequest;
import com.oep.corelms.dto.admin.OptionInput;
import com.oep.corelms.dto.admin.RequestUploadUrlRequest;
import com.oep.corelms.dto.admin.UpdateLessonContentRequest;
import com.oep.corelms.repository.AiMistakeExplanationRepository;
import com.oep.corelms.repository.AuditLogRepository;
import com.oep.corelms.repository.CourseInviteCodeRepository;
import com.oep.corelms.repository.CourseRepository;
import com.oep.corelms.repository.EnrollmentRepository;
import com.oep.corelms.repository.LessonContentRepository;
import com.oep.corelms.repository.OutboxEventRepository;
import com.oep.corelms.repository.QuestionOptionRepository;
import com.oep.corelms.repository.QuizAttemptRepository;
import com.oep.corelms.repository.QuizRepository;
import com.oep.corelms.repository.QuizResultRepository;
import com.oep.corelms.repository.SubjectRepository;
import com.oep.corelms.repository.UserRepository;
import com.oep.corelms.security.AiTutorLessonScope;
import com.oep.corelms.security.JwtTokenService;
import com.oep.corelms.service.AdminCourseService;
import com.oep.corelms.service.AdminLearningOutcomeService;
import com.oep.corelms.service.AdminLessonContentService;
import com.oep.corelms.service.AdminLessonContentService.CompleteSubtitleRequest;
import com.oep.corelms.service.AdminLessonService;
import com.oep.corelms.service.AdminModuleService;
import com.oep.corelms.service.AdminQuizQuestionService;
import com.oep.corelms.service.AdminQuizService;
import com.oep.corelms.service.AdminUserService;
import com.oep.corelms.service.AiTutorAccessPolicy;
import com.oep.corelms.service.AiTutorContentUpdateService;
import com.oep.corelms.service.AiTutorSourceReadService;
import com.oep.corelms.service.ExamLockCheckService;
import com.oep.corelms.service.ExamPanicService;
import com.oep.corelms.service.MistakeExplanationService;
import com.oep.corelms.service.StorageService;
import com.oep.coremodel.entity.course.LessonContent;
import com.oep.coremodel.entity.course.Subject;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.entity.quiz.QuizResult;
import com.oep.coremodel.entity.registration.CourseInviteCode;
import com.oep.coremodel.enums.BloomLevel;
import com.oep.coremodel.enums.ContentType;
import com.oep.coremodel.enums.CourseLifecycleStatus;
import com.oep.coremodel.enums.EnrollmentStatus;
import com.oep.coremodel.enums.LearningMode;
import com.oep.coremodel.enums.QuestionType;
import com.oep.coremodel.enums.QuizAttemptStatus;
import com.oep.coremodel.enums.QuizGradingPolicy;
import com.oep.coremodel.enums.QuizType;
import com.oep.coremodel.enums.UploadStatus;
import com.oep.coremodel.enums.UserRole;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "oep.storage.endpoint=http://localhost:9000",
        "oep.storage.access-key=oep",
        "oep.storage.secret-key=oep_secret",
        "oep.storage.bucket=oep-content",
        "spring.rabbitmq.listener.simple.auto-startup=false",
        "oep.ai-tutor.enabled=true",
        "oep.ai-tutor.service-jwt-secret=test-ai-tutor-secret-key-minimum-32-bytes-long"
})
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
class Wave4AiTutorMistakeTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.14");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    private static final HttpServer AI_SERVER = startMockAiServer();
    private static final List<RecordedRequest> RECORDED_REQUESTS = new CopyOnWriteArrayList<>();
    private static final AtomicInteger AI_USED = new AtomicInteger();
    private static final Set<String> AI_SEEN_KEYS = ConcurrentHashMap.newKeySet();

    private record RecordedRequest(String method, String path, String authorization, String body) {}

    private static HttpServer startMockAiServer() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
            server.createContext("/", Wave4AiTutorMistakeTest::handleMockAiRequest);
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException("Failed to start mock AI Tutor HTTP server", e);
        }
    }

    private static void handleMockAiRequest(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String method = exchange.getRequestMethod();
        String auth = exchange.getRequestHeaders().getFirst("Authorization");
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        RECORDED_REQUESTS.add(new RecordedRequest(method, path, auth, body));

        if (path.endsWith("/quota")) {
            int used = AI_USED.get();
            byte[] resp = ("{\"used\":" + used + ",\"limit\":20,\"remaining\":"
                    + Math.max(0, 20 - used) + ",\"resetAt\":\""
                    + Instant.now().plusSeconds(86400) + "\"}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream out = exchange.getResponseBody()) { out.write(resp); }
            return;
        }

        if (path.endsWith("/deactivate")) {
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
            return;
        }
        if (path.endsWith("/messages/stream")) {
            AI_USED.incrementAndGet();
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream;charset=UTF-8");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write("event: meta\ndata: {\"conversation_id\":\"c1\"}\n\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
                out.write("event: delta\ndata: {\"delta\":\"Gợi ý từng bước [1]\"}\n\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
                out.write("event: done\ndata: {\"answer_status\":\"ANSWERED\"}\n\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
            return;
        }
        if (path.endsWith("/messages")) {
            String key = exchange.getRequestHeaders().getFirst("Idempotency-Key");
            if (key == null || AI_SEEN_KEYS.add(key)) {
                if (AI_USED.getAndIncrement() >= 20) {
                    AI_USED.decrementAndGet();
                    byte[] resp = "{\"error\":{\"code\":\"AI_RATE_LIMITED\"}}"
                            .getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(429, resp.length);
                    try (OutputStream out = exchange.getResponseBody()) { out.write(resp); }
                    return;
                }
            }
            byte[] resp = "{\"assistant_message\":{\"content\":\"Hãy xem lại mục [1]\"}}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(201, resp.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(resp);
            }
            return;
        }
        if (path.equals("/internal/v1/ai/mistake-explain")) {
            byte[] resp = ("{\"explanation\":\"Đáp án này nhầm dấu khi áp dụng công thức.\","
                    + "\"input_tokens\":120,\"output_tokens\":45,"
                    + "\"model\":\"llama-3.3-70b\",\"prompt_version\":\"v1\"}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(resp);
            }
            return;
        }
        exchange.sendResponseHeaders(404, -1);
        exchange.close();
    }

    @AfterAll
    static void stopMockServer() {
        AI_SERVER.stop(0);
    }

    @MockBean private MinioBucketInitializer minioBucketInitializer;
    @MockBean private StorageService storageService;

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
        registry.add("oep.ai-tutor.base-url", () -> "http://localhost:" + AI_SERVER.getAddress().getPort());
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JwtTokenService jwtService;
    @Autowired UserRepository users;
    @Autowired SubjectRepository subjects;
    @Autowired CourseRepository courses;
    @Autowired CourseInviteCodeRepository inviteCodes;
    @Autowired EnrollmentRepository enrollments;
    @Autowired LessonContentRepository lessonContents;
    @Autowired OutboxEventRepository outboxEvents;
    @Autowired QuizRepository quizzes;
    @Autowired QuizAttemptRepository quizAttempts;
    @Autowired QuizResultRepository quizResults;
    @Autowired QuestionOptionRepository questionOptions;
    @Autowired AiMistakeExplanationRepository mistakeRepository;
    @Autowired AuditLogRepository auditLogs;
    @Autowired StringRedisTemplate redis;

    @Autowired AdminUserService adminUserService;
    @Autowired AdminCourseService courseService;
    @Autowired AdminModuleService moduleService;
    @Autowired AdminLessonService lessonService;
    @Autowired AdminLessonContentService contentService;
    @Autowired AdminLearningOutcomeService learningOutcomeService;
    @Autowired AdminQuizService quizService;
    @Autowired AdminQuizQuestionService quizQuestionService;
    @Autowired AiTutorContentUpdateService aiTutorContentUpdateService;
    @Autowired AiTutorSourceReadService aiTutorSourceReadService;
    @Autowired AiTutorAccessPolicy aiTutorAccessPolicy;
    @Autowired ExamPanicService examPanicService;

    @BeforeEach
    void resetMockRequestsAndPanic() {
        RECORDED_REQUESTS.clear();
        AI_USED.set(0);
        AI_SEEN_KEYS.clear();
        examPanicService.setState(false, null, null);
    }

    private User adminUser() {
        return users.findAll().stream().filter(u -> u.getRole() == UserRole.ADMIN).findFirst().orElseThrow();
    }

    private String bearer(User user) {
        return "Bearer " + jwtService.issueAccessToken(user, false);
    }

    private Enrollment enrollStudent(UUID courseId, User student, User admin, EnrollmentStatus status) {
        var courseEntity = courses.getReferenceById(courseId);
        CourseInviteCode ic = new CourseInviteCode();
        ic.setCourse(courseEntity);
        ic.setCode("W4-" + UUID.randomUUID().toString().substring(0, 6));
        ic.setCreatedBy(admin);
        ic = inviteCodes.save(ic);
        Enrollment en = new Enrollment();
        en.setCourse(courseEntity);
        en.setStudent(student);
        en.setInviteCode(ic);
        en.setStatus(status);
        return enrollments.save(en);
    }

    @Test
    void quotaSseStreamingTimestampForwardingAndCrossCourseExamLock() throws Exception {
        User admin = adminUser();
        var stuCreated = adminUserService.createStudent(
                new CreateStudentRequest("w4ai-" + UUID.randomUUID() + "@oep.local", "Wave4 AI Stu"));
        User student = users.findById(stuCreated.userId()).orElseThrow();
        String studentAuth = bearer(student);

        Subject sub = new Subject();
        sub.setName("W4AiSub-" + UUID.randomUUID());
        sub = subjects.save(sub);

        var course = courseService.create(admin.getId(), new CreateCourseRequest(
                sub.getId(), "Wave 4 AI Course", "Desc", null, null, null,
                LearningMode.FREE_NAVIGATION, BigDecimal.ZERO, 50, 70));
        var module = moduleService.create(course.id(), new CreateModuleRequest("M1", "D", 0));
        var lesson = lessonService.create(module.id(), new CreateLessonRequest("Video Lesson", "D", 0, true));
        contentService.create(lesson.id(), admin.getId(),
                new CreateLessonContentRequest(ContentType.TEXT, "Intro", 0, "Ground truth text", null));
        courseService.updateStatus(course.id(), CourseLifecycleStatus.PUBLISHED);
        Enrollment enrollment = enrollStudent(course.id(), student, admin, EnrollmentStatus.ACTIVE);

        // 1. Initial quota is 0/20
        mvc.perform(get("/api/courses/{courseId}/ai/quota", course.id())
                        .header("Authorization", studentAuth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.used").value(0))
                .andExpect(jsonPath("$.limit").value(20))
                .andExpect(jsonPath("$.remaining").value(20))
                .andExpect(jsonPath("$.resetAt").isNotEmpty());

        // 2. Active MINI_QUIZ in course allows AI Tutor + timestamp params + SSE stream
        var miniQuiz = quizService.create(course.id(), admin.getId(), new CreateQuizRequest(
                "Mini Practice", null, lesson.id(), 300, null, 3, QuizGradingPolicy.HIGHEST,
                false, false, true, false, null, QuizType.MINI_QUIZ, null));
        QuizAttempt miniAttempt = new QuizAttempt();
        miniAttempt.setQuiz(quizzes.getReferenceById(miniQuiz.id()));
        miniAttempt.setEnrollment(enrollment);
        miniAttempt.setAttemptNumber(1);
        miniAttempt.setStatus(QuizAttemptStatus.IN_PROGRESS);
        quizAttempts.save(miniAttempt);

        UUID convId = UUID.randomUUID();
        MvcResult sseInit = mvc.perform(post("/api/courses/{courseId}/ai/conversations/{conversationId}/messages/stream",
                        course.id(), convId)
                        .header("Authorization", studentAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "message", "Giải thích đoạn video này",
                                "lessonId", lesson.id(),
                                "videoTimestampSeconds", 125))))
                .andExpect(request().asyncStarted())
                .andReturn();

        MvcResult sseResult = mvc.perform(asyncDispatch(sseInit))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-cache"))
                .andExpect(header().string("X-Accel-Buffering", "no"))
                .andReturn();

        assertTrue(sseResult.getResponse().getContentType().startsWith("text/event-stream"));
        String sseText = sseResult.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(sseText.contains("event: meta"));
        assertTrue(sseText.contains("Gợi ý từng bước [1]"));
        assertTrue(sseText.contains("event: done"));

        RecordedRequest streamReq = RECORDED_REQUESTS.stream()
                .filter(r -> r.path().endsWith("/messages/stream"))
                .findFirst().orElseThrow();
        JsonNode sentBody = mapper.readTree(streamReq.body());
        assertEquals(lesson.id().toString(), sentBody.get("lesson_id").asText());
        assertEquals(125, sentBody.get("video_timestamp_seconds").asInt());
        JWTClaimsSet streamClaims = SignedJWT.parse(streamReq.authorization().substring(7)).getJWTClaimsSet();
        assertEquals(AiTutorLessonScope.sha256(List.of(lesson.id())), streamClaims.getStringClaim("lesson_scope_sha256"));

        // Non-streaming POST /messages also forwards lesson_id & video_timestamp_seconds and rejects negative timestamp
        mvc.perform(post("/api/courses/{courseId}/ai/conversations/{conversationId}/messages", course.id(), convId)
                        .header("Authorization", studentAuth)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"Hi\",\"videoTimestampSeconds\":-5}"))
                .andExpect(status().isBadRequest());

        UUID firstMessageKey = UUID.randomUUID();
        mvc.perform(post("/api/courses/{courseId}/ai/conversations/{conversationId}/messages", course.id(), convId)
                        .header("Authorization", studentAuth)
                        .header("Idempotency-Key", firstMessageKey.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "message", "Câu hỏi ở phút 1",
                                "lessonId", lesson.id(),
                                "videoTimestampSeconds", 60))))
                .andExpect(status().isCreated());

        mvc.perform(post("/api/courses/{courseId}/ai/conversations/{conversationId}/messages", course.id(), convId)
                        .header("Authorization", studentAuth)
                        .header("Idempotency-Key", firstMessageKey.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "message", "Câu hỏi ở phút 1",
                                "lessonId", lesson.id(),
                                "videoTimestampSeconds", 60))))
                .andExpect(status().isCreated());

        // Quota now shows 2 used, 18 remaining
        mvc.perform(get("/api/courses/{courseId}/ai/quota", course.id())
                        .header("Authorization", studentAuth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.used").value(2))
                .andExpect(jsonPath("$.remaining").value(18));

        // 3. Cross-course exam lock fail-closed: active MASS_EXAM in Course B blocks AI Tutor in Course A
        var courseB = courseService.create(admin.getId(), new CreateCourseRequest(
                sub.getId(), "Course B Exam", "Desc", null, null, null,
                LearningMode.FREE_NAVIGATION, BigDecimal.ZERO, 50, 70));
        var modB = moduleService.create(courseB.id(), new CreateModuleRequest("MB", "D", 0));
        var lesB = lessonService.create(modB.id(), new CreateLessonRequest("LB", "D", 0, true));
        contentService.create(lesB.id(), admin.getId(),
                new CreateLessonContentRequest(ContentType.TEXT, "Doc B", 0, "Text", null));
        courseService.updateStatus(courseB.id(), CourseLifecycleStatus.PUBLISHED);
        Enrollment enrollB = enrollStudent(courseB.id(), student, admin, EnrollmentStatus.ACTIVE);

        var massExam = quizService.create(courseB.id(), admin.getId(), new CreateQuizRequest(
                "Mass Exam B", null, null, 3600, null, 1, QuizGradingPolicy.HIGHEST,
                false, false, true, false, null, QuizType.MASS_EXAM, BigDecimal.valueOf(50),
                Instant.now().minusSeconds(60), Instant.now().plusSeconds(1800), modB.id()));
        QuizAttempt massAttempt = new QuizAttempt();
        massAttempt.setQuiz(quizzes.getReferenceById(massExam.id()));
        massAttempt.setEnrollment(enrollB);
        massAttempt.setAttemptNumber(1);
        massAttempt.setStatus(QuizAttemptStatus.IN_PROGRESS);
        quizAttempts.save(massAttempt);

        // Redis active_exam missing -> fallback to primary DB catches cross-course MASS_EXAM!
        StringRedisTemplate brokenRedis = mock(StringRedisTemplate.class);
        when(brokenRedis.opsForValue()).thenThrow(new RuntimeException("redis down"));
        ExamLockCheckService fallbackCheck = new ExamLockCheckService(
                brokenRedis, mapper, quizAttempts, null, null, null);
        assertTrue(fallbackCheck.inspectActiveExamFailClosed(student.getId()).isPresent());

        // Fail-closed: if both Redis and DB fail -> 503 EXAM_LOCK_UNAVAILABLE
        QuizAttemptRepository brokenAttempts = mock(QuizAttemptRepository.class);
        when(brokenAttempts.findActiveTimedAttempts(student.getId())).thenThrow(new RuntimeException("db down"));
        ExamLockCheckService doubleFailCheck = new ExamLockCheckService(
                brokenRedis, mapper, brokenAttempts, null, null, null);
        assertEquals(ErrorCode.EXAM_LOCK_UNAVAILABLE, assertThrows(BusinessException.class,
                () -> doubleFailCheck.inspectActiveExamFailClosed(student.getId())).getCode());

        // With active_exam:{userId} in Redis for Course B MASS_EXAM -> Course A AI Tutor blocked (409 QUIZ_LOCKED)
        String activeExamKey = ExamLockCheckService.KEY_PREFIX + student.getId();
        redis.opsForValue().set(activeExamKey, mapper.writeValueAsString(new ExamLockCheckService.ActiveExamInfo(
                massAttempt.getId(), massExam.id(), courseB.id(), "MASS_EXAM", "dev-1",
                Instant.now().plusSeconds(1800))));

        mvc.perform(post("/api/courses/{courseId}/ai/conversations/{conversationId}/messages", course.id(), convId)
                        .header("Authorization", studentAuth)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"Blocked?\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("QUIZ_LOCKED"));

        // Finish massAttempt and clear active_exam lock so quota limit test can proceed
        redis.delete(activeExamKey);
        massAttempt.setStatus(QuizAttemptStatus.GRADED);
        quizAttempts.save(massAttempt);

        // M7 is the quota authority; the public proxy forwards its 429.
        AI_USED.set(20);
        int requestsBefore = RECORDED_REQUESTS.size();

        mvc.perform(post("/api/courses/{courseId}/ai/conversations/{conversationId}/messages", course.id(), convId)
                        .header("Authorization", studentAuth)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"Over quota\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("AI_RATE_LIMITED"));
        assertEquals(requestsBefore + 1, RECORDED_REQUESTS.size());
    }

    @Test
    void mistakeCacheInv14Inv08AndAdminCrudWithRedisInvalidation() throws Exception {
        User admin = adminUser();
        String adminAuth = bearer(admin);
        var activeStuCreated = adminUserService.createStudent(
                new CreateStudentRequest("m-act-" + UUID.randomUUID() + "@oep.local", "Active Stu"));
        User activeStu = users.findById(activeStuCreated.userId()).orElseThrow();
        var archivedStuCreated = adminUserService.createStudent(
                new CreateStudentRequest("m-arc-" + UUID.randomUUID() + "@oep.local", "Archived Stu"));
        User archivedStu = users.findById(archivedStuCreated.userId()).orElseThrow();

        Subject sub = new Subject();
        sub.setName("W4MistakeSub-" + UUID.randomUUID());
        sub = subjects.save(sub);

        var course = courseService.create(admin.getId(), new CreateCourseRequest(
                sub.getId(), "Mistake Course", "Desc", null, null, null,
                LearningMode.FREE_NAVIGATION, BigDecimal.ZERO, 50, 70));
        var module = moduleService.create(course.id(), new CreateModuleRequest("M1", "D", 0));
        var lesson = lessonService.create(module.id(), new CreateLessonRequest("L1", "D", 0, true));
        contentService.create(lesson.id(), admin.getId(),
                new CreateLessonContentRequest(ContentType.TEXT, "Doc", 0, "Lesson body", null));
        courseService.updateStatus(course.id(), CourseLifecycleStatus.PUBLISHED);

        Enrollment activeEnr = enrollStudent(course.id(), activeStu, admin, EnrollmentStatus.ACTIVE);
        enrollStudent(course.id(), archivedStu, admin, EnrollmentStatus.ARCHIVED_STATIC);

        var postTest = quizService.create(course.id(), admin.getId(), new CreateQuizRequest(
                "Post Test", null, null, 600, null, 2, QuizGradingPolicy.HIGHEST,
                false, false, true, false, null, QuizType.POST_TEST, BigDecimal.valueOf(40),
                null, null, module.id()));
        var qq1 = quizQuestionService.addQuestion(postTest.id(), admin.getId(), new AddQuestionRequest(
                QuestionType.SINGLE_CHOICE, "2 + 2 = ?", null,
                List.of(new OptionInput("4", true, 0), new OptionInput("5", false, 1)), 0, BigDecimal.TEN));
        var qq2 = quizQuestionService.addQuestion(postTest.id(), admin.getId(), new AddQuestionRequest(
                QuestionType.SINGLE_CHOICE, "3 * 3 = ?", null,
                List.of(new OptionInput("9", true, 0), new OptionInput("6", false, 1)), 1, BigDecimal.TEN));

        UUID q1Id = qq1.questionId();
        UUID q1WrongOpt = qq1.options().stream().filter(o -> !o.correct()).findFirst().orElseThrow().id();
        UUID q2Id = qq2.questionId();
        UUID q2WrongOpt = qq2.options().stream().filter(o -> !o.correct()).findFirst().orElseThrow().id();

        // INV-08: POST_TEST failed (<70%) with attempts remaining -> 403 FORBIDDEN
        QuizAttempt failedAttempt1 = new QuizAttempt();
        failedAttempt1.setQuiz(quizzes.getReferenceById(postTest.id()));
        failedAttempt1.setEnrollment(activeEnr);
        failedAttempt1.setAttemptNumber(1);
        failedAttempt1.setStatus(QuizAttemptStatus.GRADED);
        failedAttempt1 = quizAttempts.save(failedAttempt1);
        QuizResult failedRes1 = new QuizResult();
        failedRes1.setAttempt(failedAttempt1);
        failedRes1.setAutoScore(BigDecimal.valueOf(5));
        failedRes1.setFinalScore(BigDecimal.valueOf(5));
        quizResults.save(failedRes1);

        mvc.perform(post("/api/courses/{courseId}/mistakes/explain", course.id())
                        .header("Authorization", bearer(activeStu))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "questionId", q1Id,
                                "selectedOptionId", q1WrongOpt,
                                "attemptId", failedAttempt1.getId()))))
                .andExpect(status().isForbidden());

        // Attempt 2 exhausts maxAttempts (2/2) -> INV-08 now permits explanation
        QuizAttempt failedAttempt2 = new QuizAttempt();
        failedAttempt2.setQuiz(quizzes.getReferenceById(postTest.id()));
        failedAttempt2.setEnrollment(activeEnr);
        failedAttempt2.setAttemptNumber(2);
        failedAttempt2.setStatus(QuizAttemptStatus.GRADED);
        failedAttempt2 = quizAttempts.save(failedAttempt2);
        QuizResult failedRes2 = new QuizResult();
        failedRes2.setAttempt(failedAttempt2);
        failedRes2.setAutoScore(BigDecimal.valueOf(5));
        failedRes2.setFinalScore(BigDecimal.valueOf(5));
        quizResults.save(failedRes2);

        // Cache MISS on ARCHIVED_STATIC -> 403 ARCHIVED_LLM_DISABLED
        mvc.perform(post("/api/courses/{courseId}/mistakes/explain", course.id())
                        .header("Authorization", bearer(archivedStu))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "questionId", q1Id,
                                "selectedOptionId", q1WrongOpt))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ARCHIVED_LLM_DISABLED"));

        // Cache MISS under system:exam-panic -> 503 EXAM_PANIC_MODE
        examPanicService.setState(true, "Mass exam running", 10);
        mvc.perform(post("/api/courses/{courseId}/mistakes/explain", course.id())
                        .header("Authorization", bearer(activeStu))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "questionId", q1Id,
                                "selectedOptionId", q1WrongOpt,
                                "attemptId", failedAttempt2.getId()))))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("EXAM_PANIC_MODE"));
        examPanicService.setState(false, null, null);

        // Cache MISS on ACTIVE -> calls Python /internal/v1/ai/mistake-explain, saves to DB + Redis, cacheHit=false
        mvc.perform(post("/api/courses/{courseId}/mistakes/explain", course.id())
                        .header("Authorization", bearer(activeStu))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "questionId", q1Id,
                                "selectedOptionId", q1WrongOpt,
                                "attemptId", failedAttempt2.getId()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cacheHit").value(false))
                .andExpect(jsonPath("$.source").value("AI_GENERATED"))
                .andExpect(jsonPath("$.model").value("llama-3.3-70b"))
                .andExpect(jsonPath("$.explanation").value("Đáp án này nhầm dấu khi áp dụng công thức."));

        String redisMistakeKey = MistakeExplanationService.cacheKey(q1Id, q1WrongOpt, "v1");
        assertNotNull(redis.opsForValue().get(redisMistakeKey));

        // Cache HIT on ARCHIVED_STATIC even during system:exam-panic -> 200 cacheHit=true!
        examPanicService.setState(true, "Panic", 10);
        mvc.perform(post("/api/courses/{courseId}/mistakes/explain", course.id())
                        .header("Authorization", bearer(archivedStu))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "questionId", q1Id,
                                "selectedOptionId", q1WrongOpt))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cacheHit").value(true))
                .andExpect(jsonPath("$.explanation").value("Đáp án này nhầm dấu khi áp dụng công thức."));
        examPanicService.setState(false, null, null);

        var savedEntry = mistakeRepository
                .findByQuestion_IdAndSelectedOption_IdAndPromptVersion(q1Id, q1WrongOpt, "v1")
                .orElseThrow();
        assertEquals(1L, savedEntry.getHitCount());

        // Admin Mistake Cache CRUD + Redis refresh & eviction
        mvc.perform(get("/api/admin/courses/{courseId}/mistake-cache", course.id())
                        .header("Authorization", adminAuth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].questionText").value("2 + 2 = ?"))
                .andExpect(jsonPath("$[0].selectedOptionText").value("5"));

        mvc.perform(put("/api/admin/courses/{courseId}/mistake-cache/{id}", course.id(), savedEntry.getId())
                        .header("Authorization", adminAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"explanation\":\"Giải thích đã được giảng viên chỉnh sửa.\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("ADMIN_EDITED"))
                .andExpect(jsonPath("$.explanation").value("Giải thích đã được giảng viên chỉnh sửa."));

        // Student immediately sees updated Redis value
        mvc.perform(post("/api/courses/{courseId}/mistakes/explain", course.id())
                        .header("Authorization", bearer(archivedStu))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "questionId", q1Id,
                                "selectedOptionId", q1WrongOpt))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cacheHit").value(true))
                .andExpect(jsonPath("$.source").value("ADMIN_EDITED"))
                .andExpect(jsonPath("$.explanation").value("Giải thích đã được giảng viên chỉnh sửa."));

        // Admin upsert new entry for q2 + delete evicts Redis
        String createdJson = mvc.perform(post("/api/admin/courses/{courseId}/mistake-cache", course.id())
                        .header("Authorization", adminAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "questionId", q2Id,
                                "selectedOptionId", q2WrongOpt,
                                "explanation", "3 nhân 3 bằng 9, không phải 6."))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("ADMIN_EDITED"))
                .andReturn().getResponse().getContentAsString();
        UUID q2CacheId = UUID.fromString(mapper.readTree(createdJson).get("id").asText());
        String q2RedisKey = MistakeExplanationService.cacheKey(q2Id, q2WrongOpt, "v1");
        assertNotNull(redis.opsForValue().get(q2RedisKey));

        mvc.perform(delete("/api/admin/courses/{courseId}/mistake-cache/{id}", course.id(), q2CacheId)
                        .header("Authorization", adminAuth))
                .andExpect(status().isNoContent());

        assertNull(redis.opsForValue().get(q2RedisKey));
        assertTrue(mistakeRepository.findById(q2CacheId).isEmpty());
        assertTrue(auditLogs.findAll().stream().anyMatch(a -> "DELETE_MISTAKE_CACHE".equals(a.getAction())));

        redis.delete(redisMistakeKey);
    }

    @Test
    void docxVttIndexingSubtitleLifecycleAndLearningOutcomePreserved() throws Exception {
        User admin = adminUser();
        Subject sub = new Subject();
        sub.setName("W4DocxVtt-" + UUID.randomUUID());
        sub = subjects.save(sub);

        var course = courseService.create(admin.getId(), new CreateCourseRequest(
                sub.getId(), "W4 Content Course", "Desc", null, null, null,
                LearningMode.FREE_NAVIGATION, BigDecimal.ZERO, 50, 70));
        var module = moduleService.create(course.id(), new CreateModuleRequest("M1", "D", 0));
        var lesson = lessonService.create(module.id(), new CreateLessonRequest("L1", "D", 0, true));

        // 1. Update TEXT content via AiTutorContentUpdateService preserves/updates learningOutcomeId
        var textContent = contentService.create(lesson.id(), admin.getId(),
                new CreateLessonContentRequest(ContentType.TEXT, "Old Title", 0, "Old body", null, null));
        // Publish course so AiTutorSourceReadService + Outbox allow reads/events
        courseService.updateStatus(course.id(), CourseLifecycleStatus.PUBLISHED);

        var lo1 = learningOutcomeService.create(course.id(), new CreateLearningOutcomeRequest(
                "LO-1", "Outcome One", "Desc", BloomLevel.APPLY, 0));
        var lo2 = learningOutcomeService.create(course.id(), new CreateLearningOutcomeRequest(
                "LO-2", "Outcome Two", "Desc", BloomLevel.UNDERSTAND, 1));

        var updatedText1 = aiTutorContentUpdateService.update(textContent.id(),
                new UpdateLessonContentRequest("Title 1", 0, "Body 1", null, lo1.id()), admin.getId());
        assertEquals(lo1.id(), updatedText1.learningOutcomeId());
        assertEquals("LO-1", updatedText1.learningOutcomeCode());

        var updatedText2 = aiTutorContentUpdateService.update(textContent.id(),
                new UpdateLessonContentRequest("New Title", 0, "New body", null, lo2.id()), admin.getId());
        assertEquals(lo2.id(), updatedText2.learningOutcomeId());
        assertEquals("LO-2", updatedText2.learningOutcomeCode());

        // 2. DOCUMENT (.docx) eligibility + AiTutorSourceReadService
        var docxContent = contentService.create(lesson.id(), admin.getId(),
                new CreateLessonContentRequest(ContentType.DOCUMENT, "Guide DOCX", 1, null, null));
        LessonContent docxEntity = lessonContents.findById(docxContent.id()).orElseThrow();
        docxEntity.setObjectKey("lesson-contents/" + docxContent.id() + "/guide.docx");
        docxEntity.setFileName("guide.docx");
        docxEntity.setMimeType("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        docxEntity.setFileSize(1024L);
        docxEntity.setUploadStatus(UploadStatus.AVAILABLE);
        lessonContents.save(docxEntity);

        when(storageService.presignView(docxEntity.getObjectKey())).thenReturn("http://minio/guide.docx");
        var docxSource = aiTutorSourceReadService.read(docxContent.id(), course.id(), lesson.id(), 1);
        assertEquals(ContentType.DOCUMENT, docxSource.contentType());
        assertEquals("guide.docx", docxSource.fileName());
        assertEquals("http://minio/guide.docx", docxSource.downloadUrl());

        // 3. Subtitle tracks remain playable but are excluded from AI Tutor indexing.
        var video = contentService.create(lesson.id(), admin.getId(),
                new CreateLessonContentRequest(ContentType.VIDEO, "Lecture Video", 2, null, null));
        LessonContent videoEntity = lessonContents.findById(video.id()).orElseThrow();
        videoEntity.setObjectKey("lesson-contents/" + video.id() + "/lec.mp4");
        videoEntity.setUploadStatus(UploadStatus.AVAILABLE);
        lessonContents.save(videoEntity);

        when(storageService.newSubtitleKey(eq(video.id()), anyString()))
                .thenAnswer(inv -> "subtitles/" + video.id() + "/" + UUID.randomUUID() + "/" + inv.getArgument(1));
        when(storageService.presignUpload(anyString(), anyString())).thenReturn("http://minio/put-sub");
        when(storageService.presignView(anyString())).thenAnswer(inv -> "http://minio/get/" + inv.getArgument(0));

        var subUp1 = contentService.requestSubtitleUploadUrl(video.id(),
                new RequestUploadUrlRequest("lec.vtt", "text/vtt", 200L));
        when(storageService.inspectObject(subUp1.objectKey()))
                .thenReturn(new StorageService.StoredObjectInfo(200L, "text/vtt"));
        when(storageService.readText(subUp1.objectKey()))
                .thenReturn("WEBVTT\n\n00:00:01.000 --> 00:00:04.000\nHello VTT");

        long outboxBefore = outboxEvents.count();
        var afterSub1 = contentService.completeSubtitleUpload(video.id(),
                new CompleteSubtitleRequest(subUp1.objectKey(), "lec.vtt", 200L));
        assertEquals("lec.vtt", afterSub1.vttFileName());
        LessonContent vAfterSub1 = lessonContents.findById(video.id()).orElseThrow();
        assertEquals(2, vAfterSub1.getVersionNumber());
        assertEquals(outboxBefore, outboxEvents.count());
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(BusinessException.class,
                () -> aiTutorSourceReadService.read(video.id(), course.id(), lesson.id(), 2)).getCode());

        // Replacing subtitle calls sync /deactivate for version 2 and bumps to version 3
        RECORDED_REQUESTS.clear();
        var subUp2 = contentService.requestSubtitleUploadUrl(video.id(),
                new RequestUploadUrlRequest("lec2.vtt", "text/vtt", 250L));
        when(storageService.inspectObject(subUp2.objectKey()))
                .thenReturn(new StorageService.StoredObjectInfo(250L, "text/vtt"));
        when(storageService.readText(subUp2.objectKey()))
                .thenReturn("WEBVTT\n\n00:00:01.000 --> 00:00:05.000\nUpdated VTT");
        contentService.completeSubtitleUpload(video.id(),
                new CompleteSubtitleRequest(subUp2.objectKey(), "lec2.vtt", 250L));
        assertTrue(RECORDED_REQUESTS.stream().anyMatch(r -> r.path().endsWith("/deactivate")
                && r.body().contains("\"version_number\":2")));
        assertEquals(3, lessonContents.findById(video.id()).orElseThrow().getVersionNumber());

        // Deleting subtitle calls sync /deactivate for version 3, bumps to version 4, and emits DEACTIVATE outbox
        RECORDED_REQUESTS.clear();
        contentService.deleteSubtitle(video.id());
        assertEquals(4, lessonContents.findById(video.id()).orElseThrow().getVersionNumber());
        assertTrue(RECORDED_REQUESTS.stream().anyMatch(r -> r.path().endsWith("/deactivate")
                && r.body().contains("\"version_number\":3")));
        assertTrue(outboxEvents.findAll().stream()
                .anyMatch(o -> o.getAggregateId().equals(video.id()) && o.getPayload().contains("\"DEACTIVATE\"")));
    }
}
