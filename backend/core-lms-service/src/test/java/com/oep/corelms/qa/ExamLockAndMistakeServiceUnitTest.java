package com.oep.corelms.qa;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.oep.corelms.repository.AiMistakeExplanationRepository;
import com.oep.corelms.repository.CourseRepository;
import com.oep.corelms.repository.QuestionOptionRepository;
import com.oep.corelms.repository.QuestionRepository;
import com.oep.corelms.repository.QuizAttemptRepository;
import com.oep.corelms.repository.QuizQuestionRepository;
import com.oep.corelms.repository.QuizResultRepository;
import com.oep.corelms.repository.RefreshTokenRepository;
import com.oep.corelms.security.AiTutorAssertionIssuer;
import com.oep.corelms.security.TokenRevocationService;
import com.oep.corelms.service.AuditLogService;
import com.oep.corelms.service.EnrollmentAccessService;
import com.oep.corelms.service.ExamLockCheckService;
import com.oep.corelms.service.ExamPanicService;
import com.oep.corelms.service.MistakeExplanationService;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.identity.RefreshToken;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.quiz.AiMistakeExplanation;
import com.oep.coremodel.entity.quiz.Question;
import com.oep.coremodel.entity.quiz.QuestionOption;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.entity.quiz.QuizQuestion;
import com.oep.coremodel.entity.quiz.QuizResult;
import com.oep.coremodel.enums.AccountStatus;
import com.oep.coremodel.enums.CourseLifecycleStatus;
import com.oep.coremodel.enums.EnrollmentStatus;
import com.oep.coremodel.enums.MistakeExplanationSource;
import com.oep.coremodel.enums.QuizAttemptStatus;
import com.oep.coremodel.enums.QuizType;
import com.oep.coremodel.enums.UserRole;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class ExamLockAndMistakeServiceUnitTest {

    private StringRedisTemplate redis;
    @SuppressWarnings("unchecked")
    private ValueOperations<String, String> valueOps;
    private ObjectMapper mapper;
    private QuizAttemptRepository attemptRepo;
    private RefreshTokenRepository refreshTokenRepo;
    private TokenRevocationService tokenRevocation;
    private AuditLogService audit;
    private ExamLockCheckService examLockCheckService;
    private ExamPanicService examPanicService;

    private CourseRepository courseRepo;
    private QuestionRepository questionRepo;
    private QuestionOptionRepository optionRepo;
    private QuizQuestionRepository quizQuestionRepo;
    private QuizResultRepository quizResultRepo;
    private AiMistakeExplanationRepository mistakeRepo;
    private EnrollmentAccessService enrollmentAccess;
    private EntityManager em;
    private MistakeExplanationService mistakeService;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        mapper = QaTestSupport.springDefaultObjectMapper();

        attemptRepo = mock(QuizAttemptRepository.class);
        refreshTokenRepo = mock(RefreshTokenRepository.class);
        tokenRevocation = mock(TokenRevocationService.class);
        audit = mock(AuditLogService.class);

        examLockCheckService = new ExamLockCheckService(
                redis, mapper, attemptRepo, refreshTokenRepo, tokenRevocation, audit);
        examPanicService = new ExamPanicService(redis, mapper);

        courseRepo = mock(CourseRepository.class);
        questionRepo = mock(QuestionRepository.class);
        optionRepo = mock(QuestionOptionRepository.class);
        quizQuestionRepo = mock(QuizQuestionRepository.class);
        quizResultRepo = mock(QuizResultRepository.class);
        mistakeRepo = mock(AiMistakeExplanationRepository.class);
        enrollmentAccess = mock(EnrollmentAccessService.class);
        em = mock(EntityManager.class);

        mistakeService = new MistakeExplanationService(
                courseRepo, questionRepo, optionRepo, attemptRepo, quizQuestionRepo, quizResultRepo,
                mistakeRepo, enrollmentAccess, examLockCheckService, examPanicService,
                redis, mapper, QaTestSupport.noOpTxManager());
        ReflectionTestUtils.setField(mistakeService, "em", em);
    }

    // -------------------------------------------------------------------------
    // ExamPanicService tests
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("ExamPanicService handles blank, boolean literal, JSON payload, TTL set/clear, and Redis error fallback")
    void examPanicServiceAllBranches() throws Exception {
        UUID ignore = UUID.randomUUID();
        assertNotNull(ignore);
        when(valueOps.get(ExamPanicService.PANIC_KEY)).thenReturn(null);
        assertFalse(examPanicService.getState().enabled());

        when(valueOps.get(ExamPanicService.PANIC_KEY)).thenReturn("   ");
        assertFalse(examPanicService.getState().enabled());

        when(valueOps.get(ExamPanicService.PANIC_KEY)).thenReturn("true");
        assertTrue(examPanicService.getState().enabled());

        when(valueOps.get(ExamPanicService.PANIC_KEY)).thenReturn("1");
        assertTrue(examPanicService.getState().enabled());

        String disabledJson = mapper.writeValueAsString(new ExamPanicService.ExamPanicState(false, "done", Instant.now()));
        when(valueOps.get(ExamPanicService.PANIC_KEY)).thenReturn(disabledJson);
        assertFalse(examPanicService.getState().enabled());

        String enabledJson = mapper.writeValueAsString(new ExamPanicService.ExamPanicState(true, "Mass exam", Instant.now()));
        when(valueOps.get(ExamPanicService.PANIC_KEY)).thenReturn(enabledJson);
        var state = examPanicService.getState();
        assertTrue(state.enabled());
        assertEquals("Mass exam", state.reason());

        when(valueOps.get(ExamPanicService.PANIC_KEY)).thenThrow(new QueryTimeoutException("Redis timeout"));
        assertFalse(examPanicService.getState().enabled());

        var cleared = examPanicService.setState(false, null, null);
        assertFalse(cleared.enabled());
        verify(redis).delete(ExamPanicService.PANIC_KEY);

        var withTtl = examPanicService.setState(true, "  Custom panic  ", 30);
        assertTrue(withTtl.enabled());
        assertEquals("Custom panic", withTtl.reason());
        verify(valueOps).set(eq(ExamPanicService.PANIC_KEY), anyString(), eq(Duration.ofMinutes(30)));

        var noTtl = examPanicService.setState(true, "   ", 0);
        assertTrue(noTtl.enabled());
        verify(valueOps).set(eq(ExamPanicService.PANIC_KEY), anyString());
    }

    // -------------------------------------------------------------------------
    // ExamLockCheckService + BUG-BE-LMS-01 tests
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("ExamLockCheckService returns empty when no Redis lock or expired lock, and ActiveExamInfo on camelCase valid lock")
    void examLockCheckRedisHappyAndExpiredPaths() throws Exception {
        UUID userId = UUID.randomUUID();
        when(valueOps.get(ExamLockCheckService.KEY_PREFIX + userId)).thenReturn(null);
        assertTrue(examLockCheckService.inspectActiveExamFailClosed(userId).isEmpty());

        var expired = new ExamLockCheckService.ActiveExamInfo(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "POST_TEST", "dev-1",
                Instant.now().minusSeconds(10));
        when(valueOps.get(ExamLockCheckService.KEY_PREFIX + userId)).thenReturn(mapper.writeValueAsString(expired));
        assertTrue(examLockCheckService.inspectActiveExamFailClosed(userId).isEmpty());

        var active = new ExamLockCheckService.ActiveExamInfo(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "POST_TEST", "dev-1",
                Instant.now().plusSeconds(600));
        when(valueOps.get(ExamLockCheckService.KEY_PREFIX + userId)).thenReturn(mapper.writeValueAsString(active));
        var res = examLockCheckService.inspectActiveExamFailClosed(userId);
        assertTrue(res.isPresent());
        assertEquals("dev-1", res.get().deviceId());
    }

    @Test
    @DisplayName("ExamLockCheckService falls back to primary DB when Redis fails, handles MINI_QUIZ, MASS_EXAM, POST_TEST, and throws EXAM_LOCK_UNAVAILABLE if DB also fails")
    void examLockCheckDbFallbackAndFailClosed() {
        UUID userId = UUID.randomUUID();
        Course course = QaTestSupport.course(UUID.randomUUID(), "CS101", "Intro", CourseLifecycleStatus.PUBLISHED);
        User student = QaTestSupport.user(userId, "s@oep.edu", UserRole.STUDENT, AccountStatus.ACTIVE);
        Enrollment enr = QaTestSupport.enrollment(UUID.randomUUID(), course, student, EnrollmentStatus.ACTIVE);

        when(valueOps.get(ExamLockCheckService.KEY_PREFIX + userId)).thenThrow(new QueryTimeoutException("Redis down"));

        Quiz miniQuiz = QaTestSupport.quiz(UUID.randomUUID(), course, QuizType.MINI_QUIZ, 300, 3);
        QuizAttempt miniAttempt = QaTestSupport.attempt(UUID.randomUUID(), miniQuiz, enr, QuizAttemptStatus.IN_PROGRESS, Instant.now());

        Quiz expiredPost = QaTestSupport.quiz(UUID.randomUUID(), course, QuizType.POST_TEST, 60, 2);
        QuizAttempt expiredPostAttempt = QaTestSupport.attempt(UUID.randomUUID(), expiredPost, enr, QuizAttemptStatus.IN_PROGRESS, Instant.now().minusSeconds(500));

        Quiz massExam = QaTestSupport.quiz(UUID.randomUUID(), course, QuizType.MASS_EXAM, 600, 1);
        massExam.setEndTime(Instant.now().plusSeconds(1200));
        QuizAttempt massAttempt = QaTestSupport.attempt(UUID.randomUUID(), massExam, enr, QuizAttemptStatus.IN_PROGRESS, Instant.now().minusSeconds(30));

        when(attemptRepo.findActiveTimedAttempts(userId)).thenReturn(List.of(miniAttempt, expiredPostAttempt, massAttempt));

        var info = examLockCheckService.inspectActiveExamFailClosed(userId);
        assertTrue(info.isPresent());
        assertEquals("MASS_EXAM", info.get().quizType());
        assertEquals(massAttempt.getId(), info.get().attemptId());

        // No active non-expired timed attempt
        Quiz untimedPost = QaTestSupport.quiz(UUID.randomUUID(), course, QuizType.POST_TEST, null, 2);
        QuizAttempt untimedAttempt = QaTestSupport.attempt(UUID.randomUUID(), untimedPost, enr, QuizAttemptStatus.IN_PROGRESS, Instant.now());
        when(attemptRepo.findActiveTimedAttempts(userId)).thenReturn(List.of(untimedAttempt));
        assertTrue(examLockCheckService.inspectActiveExamFailClosed(userId).isEmpty());

        // DB failure -> Fail-Closed 503 EXAM_LOCK_UNAVAILABLE
        when(attemptRepo.findActiveTimedAttempts(userId)).thenThrow(new QueryTimeoutException("Primary DB down"));
        BusinessException ex = assertThrows(BusinessException.class,
                () -> examLockCheckService.inspectActiveExamFailClosed(userId));
        assertEquals(ErrorCode.EXAM_LOCK_UNAVAILABLE, ex.getCode());
    }

    @Test
    @DisplayName("BUG-BE-LMS-01: Snake_case Redis active_exam JSON from assessment-service deserializes as all-null ActiveExamInfo and records null attemptId on handover")
    @SuppressWarnings("unchecked")
    void bugBeLms01SnakeCaseActiveExamJsonDeserializesToNullFields() {
        UUID userId = UUID.randomUUID();
        UUID realAttemptId = UUID.randomUUID();
        UUID realQuizId = UUID.randomUUID();
        UUID realCourseId = UUID.randomUUID();

        // Exact snake_case payload written by assessment-service ActiveExamLock
        String snakeCasePayload = String.format(
                "{\"attempt_id\":\"%s\",\"quiz_id\":\"%s\",\"course_id\":\"%s\",\"quiz_type\":\"POST_TEST\",\"device_id\":\"laptop-chrome\",\"expires_at\":\"%s\"}",
                realAttemptId, realQuizId, realCourseId, Instant.now().plusSeconds(900));
        when(valueOps.get(ExamLockCheckService.KEY_PREFIX + userId)).thenReturn(snakeCasePayload);

        // Expected: ActiveExamInfo populated with attemptId, quizId, courseId, quizType="POST_TEST", deviceId="laptop-chrome"
        // Actual (BUG-BE-LMS-01): ActiveExamInfo record uses camelCase without @JsonAlias/@JsonNaming, so all fields deserialize as null!
        Optional<ExamLockCheckService.ActiveExamInfo> result = examLockCheckService.inspectActiveExamFailClosed(userId);
        assertTrue(result.isPresent(), "expiresAt is null so info.expiresAt() == null returns Optional.of(info)");
        ExamLockCheckService.ActiveExamInfo info = result.get();
        assertNull(info.attemptId(), "BUG-BE-LMS-01: attempt_id ignored -> attemptId is null");
        assertNull(info.quizId(), "BUG-BE-LMS-01: quiz_id ignored -> quizId is null");
        assertNull(info.courseId(), "BUG-BE-LMS-01: course_id ignored -> courseId is null");
        assertNull(info.quizType(), "BUG-BE-LMS-01: quiz_type ignored -> quizType is null");
        assertNull(info.deviceId(), "BUG-BE-LMS-01: device_id ignored -> deviceId is null");
        assertNull(info.expiresAt(), "BUG-BE-LMS-01: expires_at ignored -> expiresAt is null");

        // Verify handover side effects with null fields + previous refresh token revocation
        RefreshToken prev = new RefreshToken();
        prev.setAccessJti("old-jti");
        when(refreshTokenRepo.findByUser_IdAndRevokedFalse(userId)).thenReturn(List.of(prev));

        examLockCheckService.executeHandover(userId, info, "laptop-chrome", "10.0.0.1", "Mozilla/5.0");

        assertTrue(prev.isRevoked());
        verify(tokenRevocation).revokeJti("old-jti");
        verify(tokenRevocation).revokeAllAccessTokens(userId);
        verify(valueOps).set(eq(ExamLockCheckService.KEY_PREFIX + userId), contains("\"quizType\":\"TIMED_QUIZ\""), eq(Duration.ofSeconds(60)));

        ArgumentCaptor<Map<String, Object>> metaCaptor = ArgumentCaptor.forClass(Map.class);
        verify(audit).record(eq(userId), eq("DEVICE_HANDOVER"), eq("QUIZ_ATTEMPT"), isNull(), metaCaptor.capture());
        assertEquals("null", metaCaptor.getValue().get("attemptId"));
        assertEquals("unknown", metaCaptor.getValue().get("oldDeviceId"));
    }

    // -------------------------------------------------------------------------
    // MistakeExplanationService + BUG-BE-LMS-02 tests
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("BUG-BE-LMS-02: MistakeExplanationService returns cached explanation mid-exam BEFORE checkNoBlockingExam, skips POST_TEST visibility when attemptId is omitted, and deterministic fallback leaks correctOptionText")
    void bugBeLms02MidExamCacheBypassAndPostTestAnswerLeak() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID courseId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID wrongOptionId = UUID.randomUUID();
        UUID rightOptionId = UUID.randomUUID();

        Course course = QaTestSupport.course(courseId, "SEC101", "Security", CourseLifecycleStatus.PUBLISHED);
        User student = QaTestSupport.user(userId, "student@oep.edu", UserRole.STUDENT, AccountStatus.ACTIVE);
        Enrollment enrollment = QaTestSupport.enrollment(UUID.randomUUID(), course, student, EnrollmentStatus.ACTIVE);
        Question question = QaTestSupport.questionInCourseBank(questionId, course, "Which algorithm signs OEP JWTs?");
        QuestionOption wrongOpt = QaTestSupport.option(wrongOptionId, question, "HS256", false, 1);
        QuestionOption rightOpt = QaTestSupport.option(rightOptionId, question, "RS256 asymmetric keypair", true, 2);

        when(courseRepo.findById(courseId)).thenReturn(Optional.of(course));
        when(enrollmentAccess.requireReadableEnrollment(courseId, userId)).thenReturn(enrollment);
        when(questionRepo.findById(questionId)).thenReturn(Optional.of(question));
        when(optionRepo.findById(wrongOptionId)).thenReturn(Optional.of(wrongOpt));
        when(optionRepo.findByQuestion_IdOrderByPositionAsc(questionId)).thenReturn(List.of(wrongOpt, rightOpt));

        // Simulate active timed POST_TEST lock in Redis!
        var liveLock = new ExamLockCheckService.ActiveExamInfo(
                UUID.randomUUID(), UUID.randomUUID(), courseId, "POST_TEST", "dev-1", Instant.now().plusSeconds(600));
        when(valueOps.get(ExamLockCheckService.KEY_PREFIX + userId)).thenReturn(mapper.writeValueAsString(liveLock));

        // Part A: Redis cache HIT while student is actively taking a POST_TEST (attemptId omitted -> null)
        String cacheKey = MistakeExplanationService.cacheKey(questionId, wrongOptionId, "v1");
        when(valueOps.get(cacheKey)).thenReturn(
                "{\"id\":\"" + UUID.randomUUID() + "\",\"explanation\":\"Cached: RS256 is correct\",\"source\":\"AI_GENERATED\",\"model\":\"gemini\"}");

        // Expected: QUIZ_LOCKED (423/403) because student has an active POST_TEST lock
        // Actual (BUG-BE-LMS-02): Cache hit returns BEFORE checkNoBlockingExam() and attemptId=null skips enforcePostTestVisibility()!
        var cachedResp = mistakeService.explain(userId, "STUDENT", courseId,
                new MistakeExplanationService.ExplainMistakeRequest(questionId, wrongOptionId, null));
        assertTrue(cachedResp.cacheHit());
        assertEquals("Cached: RS256 is correct", cachedResp.explanation());

        // Part B: Cache MISS with no active lock, attemptId=null on unpassed POST_TEST question, AI Tutor disabled -> deterministic fallback leaks exact correctOptionText!
        when(valueOps.get(cacheKey)).thenReturn(null);
        when(valueOps.get(ExamLockCheckService.KEY_PREFIX + userId)).thenReturn(null);
        when(valueOps.get(ExamPanicService.PANIC_KEY)).thenReturn(null);
        when(mistakeRepo.findByQuestion_IdAndSelectedOption_IdAndPromptVersion(questionId, wrongOptionId, "v1"))
                .thenReturn(Optional.empty());
        when(courseRepo.getReferenceById(courseId)).thenReturn(course);
        when(questionRepo.getReferenceById(questionId)).thenReturn(question);
        when(optionRepo.getReferenceById(wrongOptionId)).thenReturn(wrongOpt);
        when(mistakeRepo.saveAndFlush(any(AiMistakeExplanation.class))).thenAnswer(inv -> {
            AiMistakeExplanation e = inv.getArgument(0);
            e.setId(UUID.randomUUID());
            return e;
        });

        var fallbackResp = mistakeService.explain(userId, "STUDENT", courseId,
                new MistakeExplanationService.ExplainMistakeRequest(questionId, wrongOptionId, null));
        assertFalse(fallbackResp.cacheHit());
        assertEquals("deterministic-fallback", fallbackResp.model());
        assertTrue(fallbackResp.explanation().contains("RS256 asymmetric keypair"),
                "BUG-BE-LMS-02: Deterministic fallback leaks verbatim correctOptionText even when POST_TEST was not passed!");
    }

    @Test
    @DisplayName("MistakeExplanationService covers DB cache hit, POST_TEST visibility rules, cache miss guards, AI Tutor HTTP call, and Admin CRUD")
    @SuppressWarnings("unchecked")
    void mistakeExplanationServiceFullCoverage() {
        UUID userId = UUID.randomUUID();
        UUID courseId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID optionId = UUID.randomUUID();

        Course course = QaTestSupport.course(courseId, "AI201", "AI Course", CourseLifecycleStatus.PUBLISHED);
        User student = QaTestSupport.user(userId, "st@oep.edu", UserRole.STUDENT, AccountStatus.ACTIVE);
        Enrollment enrollment = QaTestSupport.enrollment(UUID.randomUUID(), course, student, EnrollmentStatus.ACTIVE);

        // Question NOT in course bank -> exercises EntityManager JPQL count query!
        Question orphanBankQuestion = new Question();
        orphanBankQuestion.setId(questionId);
        orphanBankQuestion.setQuestionText("What is backpropagation?");
        QuestionOption selectedOpt = QaTestSupport.option(optionId, orphanBankQuestion, "Random search", false, 1);

        TypedQuery<Long> countQuery = mock(TypedQuery.class);
        when(em.createQuery(contains("from QuizQuestion qq"), eq(Long.class))).thenReturn(countQuery);
        when(countQuery.setParameter(anyString(), any())).thenReturn(countQuery);
        when(countQuery.getSingleResult()).thenReturn(1L);

        when(courseRepo.findById(courseId)).thenReturn(Optional.of(course));
        when(enrollmentAccess.requireReadableEnrollment(courseId, userId)).thenReturn(enrollment);
        when(questionRepo.findById(questionId)).thenReturn(Optional.of(orphanBankQuestion));
        when(optionRepo.findById(optionId)).thenReturn(Optional.of(selectedOpt));
        when(optionRepo.findByQuestion_IdOrderByPositionAsc(questionId)).thenReturn(List.of(selectedOpt));

        // Non-student forbidden
        assertThrows(BusinessException.class, () -> mistakeService.explain(
                userId, "INSTRUCTOR", courseId,
                new MistakeExplanationService.ExplainMistakeRequest(questionId, optionId, null)));

        // POST_TEST visibility checks when attemptId IS provided
        UUID attemptId = UUID.randomUUID();
        Quiz postTest = QaTestSupport.quiz(UUID.randomUUID(), course, QuizType.POST_TEST, 600, 3);
        QuizAttempt inProgressAttempt = QaTestSupport.attempt(attemptId, postTest, enrollment, QuizAttemptStatus.IN_PROGRESS, Instant.now());
        when(attemptRepo.findById(attemptId)).thenReturn(Optional.of(inProgressAttempt));

        BusinessException inProgEx = assertThrows(BusinessException.class, () -> mistakeService.explain(
                userId, "STUDENT", courseId,
                new MistakeExplanationService.ExplainMistakeRequest(questionId, optionId, attemptId)));
        assertEquals(ErrorCode.FORBIDDEN, inProgEx.getCode());

        // Submitted POST_TEST with <70% and attempts remaining -> FORBIDDEN
        inProgressAttempt.setStatus(QuizAttemptStatus.GRADED);
        inProgressAttempt.setSnapshotPayload("{\"poolMax\":10}");
        QuizResult lowResult = new QuizResult();
        lowResult.setFinalScore(BigDecimal.valueOf(5));
        when(quizResultRepo.findByAttempt_Id(attemptId)).thenReturn(Optional.of(lowResult));
        when(attemptRepo.findByQuiz_IdAndEnrollment_IdOrderByAttemptNumberAsc(postTest.getId(), enrollment.getId()))
                .thenReturn(List.of(inProgressAttempt));

        BusinessException unpassedEx = assertThrows(BusinessException.class, () -> mistakeService.explain(
                userId, "STUDENT", courseId,
                new MistakeExplanationService.ExplainMistakeRequest(questionId, optionId, attemptId)));
        assertEquals(ErrorCode.FORBIDDEN, unpassedEx.getCode());

        // Passing score (>=70%) + DB cache HIT
        lowResult.setFinalScore(BigDecimal.valueOf(8));
        inProgressAttempt.setSnapshotPayload("invalid-json");
        QuizQuestion qq = new QuizQuestion();
        qq.setPoints(BigDecimal.TEN);
        when(quizQuestionRepo.findByQuiz_IdOrderByPositionAsc(postTest.getId())).thenReturn(List.of(qq));

        AiMistakeExplanation dbCached = new AiMistakeExplanation();
        dbCached.setId(UUID.randomUUID());
        dbCached.setCourse(course);
        dbCached.setQuestion(orphanBankQuestion);
        dbCached.setSelectedOption(selectedOpt);
        dbCached.setPromptVersion("v1");
        dbCached.setExplanation("DB cached explanation");
        dbCached.setSource(MistakeExplanationSource.ADMIN_EDITED);
        dbCached.setModel("admin-curated");
        when(mistakeRepo.findByQuestion_IdAndSelectedOption_IdAndPromptVersion(questionId, optionId, "v1"))
                .thenReturn(Optional.of(dbCached));

        var dbHitResp = mistakeService.explain(userId, "STUDENT", courseId,
                new MistakeExplanationService.ExplainMistakeRequest(questionId, optionId, attemptId));
        assertTrue(dbHitResp.cacheHit());
        assertEquals("DB cached explanation", dbHitResp.explanation());

        // Cache MISS guards: ARCHIVED_LLM_DISABLED & EXAM_PANIC_MODE & DB blocking exam
        when(mistakeRepo.findByQuestion_IdAndSelectedOption_IdAndPromptVersion(questionId, optionId, "v1"))
                .thenReturn(Optional.empty());
        enrollment.setStatus(EnrollmentStatus.ARCHIVED_STATIC);
        assertEquals(ErrorCode.ARCHIVED_LLM_DISABLED, assertThrows(BusinessException.class, () ->
                mistakeService.explain(userId, "STUDENT", courseId,
                        new MistakeExplanationService.ExplainMistakeRequest(questionId, optionId, attemptId))).getCode());

        enrollment.setStatus(EnrollmentStatus.ACTIVE);
        when(valueOps.get(ExamPanicService.PANIC_KEY)).thenReturn("true");
        assertEquals(ErrorCode.EXAM_PANIC_MODE, assertThrows(BusinessException.class, () ->
                mistakeService.explain(userId, "STUDENT", courseId,
                        new MistakeExplanationService.ExplainMistakeRequest(questionId, optionId, attemptId))).getCode());
        when(valueOps.get(ExamPanicService.PANIC_KEY)).thenReturn(null);

        // Blocking exam in DB
        TypedQuery<Long> blockingQuery = mock(TypedQuery.class);
        when(em.createQuery(contains("and a.quiz.quizType <> :mini"), eq(Long.class))).thenReturn(blockingQuery);
        when(blockingQuery.setParameter(anyString(), any())).thenReturn(blockingQuery);
        when(blockingQuery.getSingleResult()).thenReturn(1L);
        when(attemptRepo.existsByEnrollment_IdAndQuiz_Course_IdAndStatus(enrollment.getId(), courseId, QuizAttemptStatus.IN_PROGRESS))
                .thenReturn(true);
        assertEquals(ErrorCode.QUIZ_LOCKED, assertThrows(BusinessException.class, () ->
                mistakeService.explain(userId, "STUDENT", courseId,
                        new MistakeExplanationService.ExplainMistakeRequest(questionId, optionId, attemptId))).getCode());
        when(attemptRepo.existsByEnrollment_IdAndQuiz_Course_IdAndStatus(enrollment.getId(), courseId, QuizAttemptStatus.IN_PROGRESS))
                .thenReturn(false);

        // AI Tutor HTTP generation via RestClient.Builder + MockRestServiceServer + DataIntegrityViolation concurrent recovery
        RestClient.Builder realBuilder = RestClient.builder().baseUrl("http://ai-tutor.local");
        MockRestServiceServer server = MockRestServiceServer.bindTo(realBuilder).build();
        RestClient boundClient = realBuilder.build();
        RestClient.Builder builder = mock(RestClient.Builder.class);
        when(builder.baseUrl(anyString())).thenReturn(builder);
        when(builder.requestFactory(any())).thenReturn(builder);
        when(builder.build()).thenReturn(boundClient);
        AiTutorAssertionIssuer issuer = mock(AiTutorAssertionIssuer.class);
        when(issuer.issueStudent(eq(userId), eq(courseId), any())).thenReturn("hs256-assertion");
        ReflectionTestUtils.setField(mistakeService, "aiTutorEnabled", true);
        ReflectionTestUtils.setField(mistakeService, "aiTutorBaseUrl", "http://ai-tutor.local/");
        ReflectionTestUtils.setField(mistakeService, "aiAssertionIssuer", issuer);
        ReflectionTestUtils.setField(mistakeService, "restClientBuilder", builder);

        server.expect(requestTo("http://ai-tutor.local/internal/v1/ai/mistake-explain"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(withSuccess(
                        "{\"explanation\":\"Chain rule computes gradients\",\"input_tokens\":42,\"output_tokens\":88,\"model\":\"gemini-2.5-flash\",\"prompt_version\":\"v1\"}",
                        MediaType.APPLICATION_JSON));

        when(mistakeRepo.saveAndFlush(any(AiMistakeExplanation.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate key"));
        when(mistakeRepo.findByQuestion_IdAndSelectedOption_IdAndPromptVersion(questionId, optionId, "v1"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(dbCached));

        var aiResp = mistakeService.explain(userId, "STUDENT", courseId,
                new MistakeExplanationService.ExplainMistakeRequest(questionId, optionId, attemptId));
        assertFalse(aiResp.cacheHit());
        assertEquals("DB cached explanation", aiResp.explanation());
        server.verify();

        // AI Tutor 500 error -> AI_TUTOR_UNAVAILABLE
        RestClient.Builder errBuilder = RestClient.builder();
        MockRestServiceServer errServer = MockRestServiceServer.bindTo(errBuilder).build();
        ReflectionTestUtils.setField(mistakeService, "restClientBuilder", errBuilder);
        when(mistakeRepo.findByQuestion_IdAndSelectedOption_IdAndPromptVersion(questionId, optionId, "v1"))
                .thenReturn(Optional.empty());
        errServer.expect(requestTo("http://ai-tutor.local/internal/v1/ai/mistake-explain"))
                .andRespond(withServerError());
        assertEquals(ErrorCode.AI_TUTOR_UNAVAILABLE, assertThrows(BusinessException.class, () ->
                mistakeService.explain(userId, "STUDENT", courseId,
                        new MistakeExplanationService.ExplainMistakeRequest(questionId, optionId, attemptId))).getCode());

        // Admin list / upsert / update / delete
        when(courseRepo.existsById(courseId)).thenReturn(true);
        when(mistakeRepo.findByCourse_IdOrderByUpdatedAtDesc(courseId)).thenReturn(List.of(dbCached));
        assertEquals(1, mistakeService.listForCourse(courseId).size());

        reset(mistakeRepo);
        when(mistakeRepo.findByQuestion_IdAndSelectedOption_IdAndPromptVersion(questionId, optionId, "v1"))
                .thenReturn(Optional.empty());
        when(mistakeRepo.saveAndFlush(any(AiMistakeExplanation.class))).thenAnswer(inv -> {
            AiMistakeExplanation e = inv.getArgument(0);
            if (e.getId() == null) e.setId(UUID.randomUUID());
            return e;
        });

        var upserted = mistakeService.adminUpsert(courseId,
                new MistakeExplanationService.AdminUpsertMistakeRequest(questionId, optionId, null, "  Curated text  "));
        assertEquals("Curated text", upserted.explanation());
        assertEquals(MistakeExplanationSource.ADMIN_EDITED, upserted.source());

        when(mistakeRepo.findById(dbCached.getId())).thenReturn(Optional.of(dbCached));
        var updated = mistakeService.adminUpdate(courseId, dbCached.getId(),
                new MistakeExplanationService.AdminUpdateMistakeRequest("  Refined text  "));
        assertEquals("Refined text", updated.explanation());

        mistakeService.adminDelete(courseId, dbCached.getId());
        verify(mistakeRepo).delete(dbCached);
        verify(redis).delete(MistakeExplanationService.cacheKey(questionId, optionId, "v1"));
    }
}
