package com.oep.corelms;

import com.oep.corelms.config.MinioBucketInitializer;
import com.oep.corelms.dto.admin.AddQuestionRequest;
import com.oep.corelms.dto.admin.OptionInput;
import com.oep.corelms.dto.admin.CreateCourseRequest;
import com.oep.corelms.dto.admin.CreateLessonContentRequest;
import com.oep.corelms.dto.admin.CreateLessonRequest;
import com.oep.corelms.dto.admin.CreateModuleRequest;
import com.oep.corelms.dto.admin.CreateQuizRequest;
import com.oep.corelms.dto.admin.CreateStudentRequest;
import com.oep.corelms.dto.admin.QuizResponse;
import com.oep.corelms.dto.admin.UpdateQuizRequest;
import com.oep.corelms.repository.AuditLogRepository;
import com.oep.corelms.repository.CourseInviteCodeRepository;
import com.oep.corelms.repository.CourseRepository;
import com.oep.corelms.repository.EnrollmentRepository;
import com.oep.corelms.repository.QuizAttemptRepository;
import com.oep.corelms.repository.QuizRepository;
import com.oep.corelms.repository.SubjectRepository;
import com.oep.corelms.repository.UserRepository;
import com.oep.corelms.security.JwtTokenService;
import com.oep.corelms.service.AdminCourseService;
import com.oep.corelms.service.AdminLessonContentService;
import com.oep.corelms.service.AdminLessonService;
import com.oep.corelms.service.AdminModuleService;
import com.oep.corelms.service.AdminQuizQuestionService;
import com.oep.corelms.service.AdminQuizService;
import com.oep.corelms.service.AdminUserService;
import com.oep.corelms.service.AiTutorAccessPolicy;
import com.oep.corelms.service.ExamLockCheckService;
import com.oep.corelms.service.ExamPanicService;
import com.oep.corelms.service.ExamPrewarmService;
import com.oep.coremodel.entity.course.Subject;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.entity.registration.CourseInviteCode;
import com.oep.coremodel.enums.ContentType;
import com.oep.coremodel.enums.CourseLifecycleStatus;
import com.oep.coremodel.enums.EnrollmentStatus;
import com.oep.coremodel.enums.LearningMode;
import com.oep.coremodel.enums.QuestionType;
import com.oep.coremodel.enums.QuizAttemptStatus;
import com.oep.coremodel.enums.QuizGradingPolicy;
import com.oep.coremodel.enums.QuizType;
import com.oep.coremodel.enums.UserRole;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
class Wave3AdminExamOpsTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.14");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @MockBean private MinioBucketInitializer minioBucketInitializer;
    @MockBean private AmqpAdmin amqpAdmin;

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

    @Autowired MockMvc mvc;
    @Autowired JwtTokenService jwtService;
    @Autowired UserRepository users;
    @Autowired SubjectRepository subjects;
    @Autowired CourseRepository courses;
    @Autowired CourseInviteCodeRepository inviteCodes;
    @Autowired EnrollmentRepository enrollments;
    @Autowired AdminCourseService courseService;
    @Autowired AdminModuleService moduleService;
    @Autowired AdminLessonService lessonService;
    @Autowired AdminLessonContentService contentService;
    @Autowired AdminQuizService quizService;
    @Autowired AdminQuizQuestionService quizQuestionService;
    @Autowired AdminUserService adminUserService;
    @Autowired QuizRepository quizzes;
    @Autowired QuizAttemptRepository quizAttempts;
    @Autowired AiTutorAccessPolicy aiTutorPolicy;
    @Autowired AuditLogRepository auditLogs;
    @Autowired StringRedisTemplate redis;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper mapper;

    private User adminUser() {
        return users.findAll().stream().filter(u -> u.getRole() == UserRole.ADMIN).findFirst().orElseThrow();
    }

    private String adminBearer() {
        User admin = adminUser();
        return "Bearer " + jwtService.issueAccessToken(admin, false);
    }

    @Test
    void quizTypesEnforceMaxAttemptsWindowPrewarmAndAiPolicy() throws Exception {
        User admin = adminUser();
        Subject sub = new Subject();
        sub.setName("W3Sub-" + UUID.randomUUID());
        sub = subjects.save(sub);

        var course = courseService.create(admin.getId(), new CreateCourseRequest(
                sub.getId(), "Wave 3 Course", "Desc", null, null, null, LearningMode.FREE_NAVIGATION, BigDecimal.ZERO, 50, 70));
        var module = moduleService.create(course.id(), new CreateModuleRequest("Module 1", "D", 0));
        var lesson = lessonService.create(module.id(), new CreateLessonRequest("Lesson 1", "D", 0, true));
        contentService.create(lesson.id(), admin.getId(),
                new CreateLessonContentRequest(ContentType.TEXT, "Doc", 0, "Content", null));
        courseService.updateStatus(course.id(), CourseLifecycleStatus.PUBLISHED);

        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        // startTime >= endTime rejected
        assertEquals(ErrorCode.VALIDATION_FAILED, assertThrows(BusinessException.class, () ->
                quizService.create(course.id(), admin.getId(), new CreateQuizRequest(
                        "Bad Window", null, null, 1800, null, 1, QuizGradingPolicy.HIGHEST,
                        false, false, true, false, null, QuizType.MASS_EXAM, null,
                        now.plus(2, ChronoUnit.HOURS), now.plus(1, ChronoUnit.HOURS), module.id()))).getCode());

        // PRE_TEST & MASS_EXAM reject maxAttempts > 1 and default to 1 when null/1
        assertEquals(ErrorCode.VALIDATION_FAILED, assertThrows(BusinessException.class, () ->
                quizService.create(course.id(), admin.getId(), new CreateQuizRequest(
                        "Pre Test Invalid", null, null, 600, null, 5, QuizGradingPolicy.HIGHEST,
                        false, false, true, false, null, QuizType.PRE_TEST, null,
                        null, null, module.id()))).getCode());
        QuizResponse preTest = quizService.create(course.id(), admin.getId(), new CreateQuizRequest(
                "Pre Test", null, null, 600, null, null, QuizGradingPolicy.HIGHEST,
                false, false, true, false, null, QuizType.PRE_TEST, null,
                null, null, module.id()));
        assertEquals(1, preTest.maxAttempts());
        assertEquals(module.id(), preTest.moduleId());

        Instant startTime = now.minus(5, ChronoUnit.MINUTES);
        Instant endTime = now.plus(55, ChronoUnit.MINUTES);
        assertEquals(ErrorCode.VALIDATION_FAILED, assertThrows(BusinessException.class, () ->
                quizService.create(course.id(), admin.getId(), new CreateQuizRequest(
                        "Mass Exam Invalid", null, null, 3600, null, 5, QuizGradingPolicy.HIGHEST,
                        false, false, true, false, null, QuizType.MASS_EXAM, BigDecimal.valueOf(50),
                        startTime, endTime, module.id()))).getCode());
        QuizResponse massExam = quizService.create(course.id(), admin.getId(), new CreateQuizRequest(
                "Mass Exam", null, null, 3600, null, 1, QuizGradingPolicy.HIGHEST,
                false, false, true, false, null, QuizType.MASS_EXAM, BigDecimal.valueOf(50),
                startTime, endTime, module.id()));
        assertEquals(1, massExam.maxAttempts());
        assertEquals(startTime, massExam.startTime());
        assertEquals(endTime, massExam.endTime());
        assertEquals(module.id(), massExam.moduleId());

        // Update rejects maxAttempts > 1 and keeps maxAttempts = 1 for MASS_EXAM
        assertEquals(ErrorCode.VALIDATION_FAILED, assertThrows(BusinessException.class, () ->
                quizService.update(massExam.id(), new UpdateQuizRequest(
                        "Mass Exam Bad Update", null, null, 3600, null, 3, QuizGradingPolicy.HIGHEST,
                        false, false, true, false, null, massExam.version(), QuizType.MASS_EXAM, BigDecimal.valueOf(50),
                        startTime, endTime, module.id()))).getCode());
        QuizResponse updatedMass = quizService.update(massExam.id(), new UpdateQuizRequest(
                "Mass Exam Updated", null, null, 3600, null, 1, QuizGradingPolicy.HIGHEST,
                false, false, true, false, null, massExam.version(), QuizType.MASS_EXAM, BigDecimal.valueOf(50),
                startTime, endTime, module.id()));
        assertEquals(1, updatedMass.maxAttempts());

        // Add questions (choice + keyword fill) and prewarm
        quizQuestionService.addQuestion(massExam.id(), admin.getId(), new AddQuestionRequest(
                QuestionType.SINGLE_CHOICE, "What is 2+2?", null,
                List.of(new OptionInput("4", true, 0), new OptionInput("5", false, 1)), 0, BigDecimal.TEN));
        quizQuestionService.addQuestion(massExam.id(), admin.getId(), new AddQuestionRequest(
                QuestionType.KEYWORD_FILL, "Capital of France?", "Paris", List.of(), 1, BigDecimal.TEN));

        mvc.perform(post("/api/admin/quizzes/{quizId}/prewarm", massExam.id())
                        .header("Authorization", adminBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quizId").value(massExam.id().toString()))
                .andExpect(jsonPath("$.questionCount").value(2));

        String publicJson = redis.opsForValue().get(ExamPrewarmService.PUBLIC_KEY_PREFIX + massExam.id());
        String keyJson = redis.opsForValue().get(ExamPrewarmService.GRADING_KEY_PREFIX + massExam.id());
        assertNotNull(publicJson);
        assertNotNull(keyJson);
        assertFalse(publicJson.contains("\"correct\""), "Public prewarm payload must not leak option correctness");
        assertFalse(publicJson.contains("Paris"), "Public prewarm payload must not leak keywordAnswer");
        assertTrue(keyJson.contains("Paris"), "Grading key payload should contain keywordAnswer");
        assertTrue(keyJson.contains("correctOptionIds"));
        assertTrue(auditLogs.findAll().stream().anyMatch(a -> "PREWARM_QUIZ".equals(a.getAction())));

        // AI Tutor policy: MINI_QUIZ IN_PROGRESS allowed, POST_TEST IN_PROGRESS blocked
        var stuRes = adminUserService.createStudent(new CreateStudentRequest("w3stu-" + UUID.randomUUID() + "@oep.local", "W3 Stu"));
        var courseEntity = courses.getReferenceById(course.id());
        CourseInviteCode ic = new CourseInviteCode();
        ic.setCourse(courseEntity);
        ic.setCode("W3-" + UUID.randomUUID().toString().substring(0, 6));
        ic.setCreatedBy(admin);
        ic = inviteCodes.save(ic);
        Enrollment enrollment = new Enrollment();
        enrollment.setCourse(courseEntity);
        enrollment.setStudent(users.getReferenceById(stuRes.userId()));
        enrollment.setInviteCode(ic);
        enrollment.setStatus(EnrollmentStatus.ACTIVE);
        enrollment = enrollments.save(enrollment);

        QuizResponse miniQuiz = quizService.create(course.id(), admin.getId(), new CreateQuizRequest(
                "Mini Practice", null, lesson.id(), 300, null, 3, QuizGradingPolicy.HIGHEST,
                false, false, true, false, null, QuizType.MINI_QUIZ, null));
        QuizAttempt miniAttempt = new QuizAttempt();
        miniAttempt.setQuiz(quizzes.getReferenceById(miniQuiz.id()));
        miniAttempt.setEnrollment(enrollment);
        miniAttempt.setAttemptNumber(1);
        miniAttempt.setStatus(QuizAttemptStatus.IN_PROGRESS);
        miniAttempt = quizAttempts.save(miniAttempt);

        assertDoesNotThrow(() -> aiTutorPolicy.requireCourseAccess(stuRes.userId(), "STUDENT", course.id()));

        // Fallback DB exam lock check skips MINI_QUIZ and detects MASS_EXAM with real quizType and endTime + 30s
        QuizAttempt massAttempt = new QuizAttempt();
        massAttempt.setQuiz(quizzes.getReferenceById(massExam.id()));
        massAttempt.setEnrollment(enrollment);
        massAttempt.setAttemptNumber(1);
        massAttempt.setStatus(QuizAttemptStatus.IN_PROGRESS);
        quizAttempts.save(massAttempt);

        assertEquals(ErrorCode.QUIZ_LOCKED, assertThrows(BusinessException.class, () ->
                aiTutorPolicy.requireCourseAccess(stuRes.userId(), "STUDENT", course.id())).getCode());

        // Also verify ExamLockCheckService fallback uses real quizType and MASS_EXAM endTime+30s
        StringRedisTemplate brokenRedis = mock(StringRedisTemplate.class);
        when(brokenRedis.opsForValue()).thenThrow(new RuntimeException("redis down"));
        ExamLockCheckService fallbackSvc = new ExamLockCheckService(
                brokenRedis, mapper, quizAttempts, null, null, null);
        var activeInfo = fallbackSvc.inspectActiveExamFailClosed(stuRes.userId()).orElseThrow();
        assertEquals("MASS_EXAM", activeInfo.quizType());
        assertEquals(endTime.plusSeconds(30), activeInfo.expiresAt());

        // Cleanup redis
        redis.delete(ExamPrewarmService.PUBLIC_KEY_PREFIX + massExam.id());
        redis.delete(ExamPrewarmService.GRADING_KEY_PREFIX + massExam.id());
    }

    @Test
    void adminOpsExamPanicModeTogglesRedisAndExtendsStatus() throws Exception {
        when(amqpAdmin.getQueueInfo(anyString())).thenReturn(new QueueInformation("q", 7, 4));

        mvc.perform(put("/api/admin/ops/exam-panic")
                        .header("Authorization", adminBearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":true,\"reason\":\"500 CCU Mass Exam\",\"ttlMinutes\":30}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.reason").value("500 CCU Mass Exam"));

        assertNotNull(redis.opsForValue().get(ExamPanicService.PANIC_KEY));

        mvc.perform(get("/api/admin/ops/exam-panic")
                        .header("Authorization", adminBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true));

        mvc.perform(get("/api/admin/ops/status")
                        .header("Authorization", adminBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.examPanicMode").value(true))
                .andExpect(jsonPath("$.examPanicReason").value("500 CCU Mass Exam"))
                .andExpect(jsonPath("$.examSubmissionQueue.messages").value(7))
                .andExpect(jsonPath("$.examSubmissionQueue.consumers").value(4));

        mvc.perform(put("/api/admin/ops/exam-panic")
                        .header("Authorization", adminBearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false));

        assertNull(redis.opsForValue().get(ExamPanicService.PANIC_KEY));
        assertTrue(auditLogs.findAll().stream().anyMatch(a -> "TOGGLE_EXAM_PANIC_MODE".equals(a.getAction())));
    }
}
