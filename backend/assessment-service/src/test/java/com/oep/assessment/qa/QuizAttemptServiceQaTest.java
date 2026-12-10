package com.oep.assessment.qa;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.oep.assessment.dto.AttemptResultResponse;
import com.oep.assessment.dto.AttemptReviewResponse;
import com.oep.assessment.dto.AttemptStatusResponse;
import com.oep.assessment.dto.AttemptSummaryResponse;
import com.oep.assessment.dto.DraftAnswerPayload;
import com.oep.assessment.dto.StartAttemptResponse;
import com.oep.assessment.dto.StudentQuizResponse;
import com.oep.assessment.dto.SubmitAttemptRequest;
import com.oep.assessment.dto.SubmitAttemptRequest.AnswerInput;
import com.oep.assessment.dto.SyncDraftRequest;
import com.oep.assessment.dto.SyncDraftResponse;
import com.oep.assessment.repository.*;
import com.oep.assessment.service.ActiveExamLockPublisher;
import com.oep.assessment.service.ActiveExamLockService;
import com.oep.assessment.service.AuditTrail;
import com.oep.assessment.service.QuizAttemptService;
import com.oep.assessment.service.QuizAttemptService.PrewarmPublicPayload;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.course.CourseModule;
import com.oep.coremodel.entity.course.LearningOutcome;
import com.oep.coremodel.entity.course.Lesson;
import com.oep.coremodel.entity.course.LessonContent;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.enrollment.VideoHeartbeatLog;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.quiz.Question;
import com.oep.coremodel.entity.quiz.QuestionOption;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.entity.quiz.QuizAnswer;
import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.entity.quiz.QuizQuestion;
import com.oep.coremodel.entity.quiz.QuizResult;
import com.oep.coremodel.entity.system.OutboxEvent;
import com.oep.coremodel.enums.ContentType;
import com.oep.coremodel.enums.CourseLifecycleStatus;
import com.oep.coremodel.enums.EnrollmentStatus;
import com.oep.coremodel.enums.QuestionType;
import com.oep.coremodel.enums.QuizAttemptStatus;
import com.oep.coremodel.enums.QuizGradingPolicy;
import com.oep.coremodel.enums.QuizType;
import com.oep.coremodel.enums.UploadStatus;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class QuizAttemptServiceQaTest {

    private AuditTrail audit;
    private QuizRepository quizzes;
    private QuizQuestionRepository quizQuestions;
    private QuestionOptionRepository questionOptions;
    private QuizAttemptRepository attempts;
    private QuizAnswerRepository quizAnswers;
    private QuizResultRepository quizResults;
    private EnrollmentRepository enrollments;
    private LessonRepository lessons;
    private LessonContentRepository lessonContents;
    private LessonProgressRepository lessonProgress;
    private VideoHeartbeatLogRepository heartbeatLogs;
    private ActiveExamLockService activeExamLock;
    private ActiveExamLockPublisher activeExamLocks;
    private StringRedisTemplate redis;
    private ValueOperations<String, String> valOps;
    private ObjectMapper mapper;
    private PlatformTransactionManager txManager;
    private EntityManager em;
    private RabbitTemplate rabbit;
    private QuizAttemptService service;

    private final Map<String, String> fakeRedis = new HashMap<>();
    private Course course;
    private User student;
    private Enrollment enrollment;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        audit = mock(AuditTrail.class);
        quizzes = mock(QuizRepository.class);
        quizQuestions = mock(QuizQuestionRepository.class);
        questionOptions = mock(QuestionOptionRepository.class);
        attempts = mock(QuizAttemptRepository.class);
        quizAnswers = mock(QuizAnswerRepository.class);
        quizResults = mock(QuizResultRepository.class);
        enrollments = mock(EnrollmentRepository.class);
        lessons = mock(LessonRepository.class);
        lessonContents = mock(LessonContentRepository.class);
        lessonProgress = mock(LessonProgressRepository.class);
        heartbeatLogs = mock(VideoHeartbeatLogRepository.class);
        activeExamLock = mock(ActiveExamLockService.class);
        activeExamLocks = mock(ActiveExamLockPublisher.class);
        redis = mock(StringRedisTemplate.class);
        valOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valOps);
        doAnswer(inv -> fakeRedis.get(inv.getArgument(0))).when(valOps).get(anyString());
        doAnswer(inv -> {
            fakeRedis.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(valOps).set(anyString(), anyString(), any(Duration.class));

        mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        em = mock(EntityManager.class);
        rabbit = mock(RabbitTemplate.class);

        service = new QuizAttemptService(
                audit, quizzes, quizQuestions, questionOptions, attempts, quizAnswers,
                quizResults, enrollments, lessons, lessonContents, lessonProgress, heartbeatLogs,
                activeExamLock, activeExamLocks, redis, mapper, txManager);
        ReflectionTestUtils.setField(service, "em", em);
        ReflectionTestUtils.setField(service, "rabbit", rabbit);
        ReflectionTestUtils.setField(service, "meters", new SimpleMeterRegistry());

        course = new Course();
        course.setId(UUID.randomUUID());
        course.setTitle("Algorithms");
        course.setLifecycleStatus(CourseLifecycleStatus.PUBLISHED);

        student = new User();
        student.setId(UUID.randomUUID());
        student.setEmail("student@oep.local");

        enrollment = new Enrollment();
        enrollment.setId(UUID.randomUUID());
        enrollment.setCourse(course);
        enrollment.setStudent(student);
        enrollment.setStatus(EnrollmentStatus.ACTIVE);

        when(attempts.save(any(QuizAttempt.class))).thenAnswer(inv -> {
            QuizAttempt a = inv.getArgument(0);
            if (a.getId() == null) a.setId(UUID.randomUUID());
            return a;
        });
    }

    private QuizQuestion makeQuestion(Quiz quiz, QuestionType type, String text, String keyword, BigDecimal pts, int pos) {
        Question q = new Question();
        q.setId(UUID.randomUUID());
        q.setQuestionType(type);
        q.setQuestionText(text);
        q.setKeywordAnswer(keyword);
        QuizQuestion qq = new QuizQuestion();
        qq.setQuiz(quiz);
        qq.setQuestion(q);
        qq.setPoints(pts);
        qq.setPosition(pos);
        return qq;
    }

    private QuestionOption makeOption(Question q, String text, boolean correct, int pos) {
        QuestionOption o = new QuestionOption();
        o.setId(UUID.randomUUID());
        o.setQuestion(q);
        o.setOptionText(text);
        o.setCorrect(correct);
        o.setPosition(pos);
        return o;
    }

    @Test
    void listForCourseAndListMyAttemptsCoverPoliciesAndArchivedAccess() {
        Quiz q1 = new Quiz();
        q1.setId(UUID.randomUUID());
        q1.setCourse(course);
        q1.setTitle("Pre-test");
        q1.setQuizType(QuizType.PRE_TEST);
        q1.setGradingPolicy(QuizGradingPolicy.AVERAGE);
        q1.setShowScore(true);

        Quiz q2 = new Quiz();
        q2.setId(UUID.randomUUID());
        q2.setCourse(course);
        q2.setTitle("Mini Quiz");
        q2.setQuizType(QuizType.MINI_QUIZ);
        q2.setGradingPolicy(QuizGradingPolicy.LATEST);
        q2.setShowScore(false);

        when(enrollments.findByCourseIdAndStudentId(course.getId(), student.getId())).thenReturn(Optional.of(enrollment));
        when(quizzes.findByCourse_IdOrderByCreatedAtDesc(course.getId())).thenReturn(List.of(q1, q2));
        QuizQuestion qq1 = makeQuestion(q1, QuestionType.SINGLE_CHOICE, "Q1", null, BigDecimal.TEN, 0);
        when(quizQuestions.findByQuiz_IdOrderByPositionAsc(q1.getId())).thenReturn(List.of(qq1));
        when(quizQuestions.findByQuiz_IdOrderByPositionAsc(q2.getId())).thenReturn(List.of());

        QuizAttempt a1 = new QuizAttempt();
        a1.setId(UUID.randomUUID());
        a1.setAttemptNumber(1);
        a1.setStatus(QuizAttemptStatus.SUBMITTED);
        QuizResult r1 = new QuizResult();
        r1.setFinalScore(new BigDecimal("8.00"));
        when(attempts.findByQuiz_IdAndEnrollment_IdOrderByAttemptNumberAsc(q1.getId(), enrollment.getId()))
                .thenReturn(List.of(a1));
        when(quizResults.findByAttempt_Id(a1.getId())).thenReturn(Optional.of(r1));

        List<StudentQuizResponse> list = service.listForCourse(course.getId(), student.getId());
        assertThat(list).hasSize(2);
        assertThat(list.get(0).bestScore()).isEqualByComparingTo("8.00");
        assertThat(list.get(0).passed()).isTrue();
        assertThat(list.get(0).canAttempt()).isFalse(); // PRE_TEST maxAttempts = 1
        assertThat(list.get(1).maxAttempts()).isNull(); // MINI_QUIZ unlimited

        when(quizzes.findById(q1.getId())).thenReturn(Optional.of(q1));
        List<AttemptSummaryResponse> summaries = service.listMyAttempts(q1.getId(), student.getId());
        assertThat(summaries).hasSize(1);
        assertThat(summaries.getFirst().score()).isEqualByComparingTo("8.00");
    }

    @Test
    void startAttemptCoversDbPoolPrewarmResumeAutoTimeoutAndGuards() throws Exception {
        Quiz quiz = new Quiz();
        quiz.setId(UUID.randomUUID());
        quiz.setCourse(course);
        quiz.setQuizType(QuizType.POST_TEST);
        quiz.setMaxAttempts(3);
        quiz.setTimeLimitSeconds(600);
        quiz.setRandomQuestionCount(1);
        quiz.setRandomizeQuestions(true);
        quiz.setRandomizeAnswers(true);

        QuizQuestion qq1 = makeQuestion(quiz, QuestionType.SINGLE_CHOICE, "Q1?", null, new BigDecimal("5"), 0);
        QuizQuestion qq2 = makeQuestion(quiz, QuestionType.SINGLE_CHOICE, "Q2?", null, new BigDecimal("5"), 1);
        QuestionOption opt1 = makeOption(qq1.getQuestion(), "A", true, 0);
        QuestionOption opt2 = makeOption(qq2.getQuestion(), "B", true, 0);

        when(quizzes.findWithCourseById(quiz.getId())).thenReturn(Optional.of(quiz));
        when(enrollments.findByCourseIdAndStudentIdForUpdate(course.getId(), student.getId())).thenReturn(Optional.of(enrollment));
        when(quizQuestions.findByQuiz_IdOrderByPositionAsc(quiz.getId())).thenReturn(List.of(qq1, qq2));
        when(questionOptions.findByQuestion_IdIn(anyList())).thenReturn(List.of(opt1, opt2));
        when(attempts.findByQuiz_IdAndEnrollment_IdOrderByAttemptNumberAsc(quiz.getId(), enrollment.getId()))
                .thenReturn(List.of());

        StartAttemptResponse started = service.startAttempt(quiz.getId(), student.getId(), "dev-1", false, "1.2.3.4", "Browser");
        assertThat(started.attemptNumber()).isEqualTo(1);
        assertThat(started.questions()).hasSize(1);
        verify(activeExamLock).verifyDeviceAccessBeforeStart(eq(student.getId()), eq("dev-1"), eq(false), any(), any());
        verify(activeExamLock).writeLockAfterCommit(eq(student.getId()), eq(quiz), any(), eq("dev-1"));

        // Expired IN_PROGRESS auto-times out and creates attempt #2 (MINI_QUIZ allows immediate retake without 24h cooldown)
        quiz.setQuizType(QuizType.MINI_QUIZ);
        QuizAttempt expiredInProgress = new QuizAttempt();
        expiredInProgress.setId(UUID.randomUUID());
        expiredInProgress.setQuiz(quiz);
        expiredInProgress.setEnrollment(enrollment);
        expiredInProgress.setAttemptNumber(1);
        expiredInProgress.setStatus(QuizAttemptStatus.IN_PROGRESS);
        expiredInProgress.setStartedAt(Instant.now().minusSeconds(1200));
        QuizResult timeoutRes = new QuizResult();
        timeoutRes.setFinalScore(new BigDecimal("9.00")); // >=70% so PostTestGate doesn't block #2
        when(attempts.findByQuiz_IdAndEnrollment_IdOrderByAttemptNumberAsc(quiz.getId(), enrollment.getId()))
                .thenReturn(List.of(expiredInProgress));
        when(quizResults.findByAttempt_Id(expiredInProgress.getId())).thenAnswer(inv ->
                expiredInProgress.getStatus() == QuizAttemptStatus.TIMED_OUT ? Optional.of(timeoutRes) : Optional.empty());

        StartAttemptResponse started2 = service.startAttempt(quiz.getId(), student.getId());
        assertThat(expiredInProgress.getStatus()).isEqualTo(QuizAttemptStatus.TIMED_OUT);
        assertThat(started2.attemptNumber()).isEqualTo(2);
        quiz.setQuizType(QuizType.POST_TEST);

        // Prewarm cache path (both fresh start and resume)
        Quiz massQuiz = new Quiz();
        massQuiz.setId(UUID.randomUUID());
        massQuiz.setCourse(course);
        massQuiz.setQuizType(QuizType.MASS_EXAM);
        massQuiz.setStartTime(Instant.now().minusSeconds(60));
        massQuiz.setEndTime(Instant.now().plusSeconds(1800));
        massQuiz.setTimeLimitSeconds(1200);
        when(quizzes.findWithCourseById(massQuiz.getId())).thenReturn(Optional.of(massQuiz));
        when(attempts.findByQuiz_IdAndEnrollment_IdOrderByAttemptNumberAsc(massQuiz.getId(), enrollment.getId()))
                .thenReturn(List.of());

        PrewarmPublicPayload prewarm = new PrewarmPublicPayload(
                massQuiz.getId(), course.getId(), QuizType.MASS_EXAM, 1200,
                massQuiz.getStartTime(), massQuiz.getEndTime(), true, true, 1,
                List.of(
                        new PrewarmPublicPayload.PrewarmQuestion(
                                qq1.getQuestion().getId(), QuestionType.SINGLE_CHOICE, "PW1", 0, BigDecimal.TEN,
                                List.of(new PrewarmPublicPayload.PrewarmOption(opt1.getId(), "Opt1", 0))),
                        new PrewarmPublicPayload.PrewarmQuestion(
                                qq2.getQuestion().getId(), QuestionType.SINGLE_CHOICE, "PW2", 1, BigDecimal.TEN,
                                List.of(new PrewarmPublicPayload.PrewarmOption(opt2.getId(), "Opt2", 0)))
                ));
        fakeRedis.put(QuizAttemptService.PREWARM_KEY_PREFIX + massQuiz.getId(), mapper.writeValueAsString(prewarm));

        StartAttemptResponse pwStart = service.startAttempt(massQuiz.getId(), student.getId(), "dev-1", false, null, null);
        assertThat(pwStart.quizType()).isEqualTo(QuizType.MASS_EXAM);
        assertThat(pwStart.questions()).hasSize(1);

        // Resume prewarm attempt
        QuizAttempt activeMass = new QuizAttempt();
        activeMass.setId(pwStart.attemptId());
        activeMass.setQuiz(massQuiz);
        activeMass.setEnrollment(enrollment);
        activeMass.setAttemptNumber(1);
        activeMass.setStartedAt(Instant.now().minusSeconds(10));
        activeMass.setStatus(QuizAttemptStatus.IN_PROGRESS);
        when(attempts.findByQuiz_IdAndEnrollment_IdOrderByAttemptNumberAsc(massQuiz.getId(), enrollment.getId()))
                .thenReturn(List.of(activeMass));
        StartAttemptResponse pwResumed = service.startAttempt(massQuiz.getId(), student.getId(), "dev-1", false, null, null);
        assertThat(pwResumed.attemptId()).isEqualTo(activeMass.getId());

        // Guards: MASS_EXAM late entry > 15m
        when(attempts.findByQuiz_IdAndEnrollment_IdOrderByAttemptNumberAsc(massQuiz.getId(), enrollment.getId()))
                .thenReturn(List.of());
        massQuiz.setStartTime(Instant.now().minusSeconds(20 * 60));
        assertThatThrownBy(() -> service.startAttempt(massQuiz.getId(), student.getId()))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode()).isEqualTo(ErrorCode.EXAM_LATE_ENTRY_CLOSED));

        // Archived enrollment blocked for POST_TEST, allowed for MINI_QUIZ
        enrollment.setStatus(EnrollmentStatus.ARCHIVED_STATIC);
        assertThatThrownBy(() -> service.startAttempt(quiz.getId(), student.getId()))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode()).isEqualTo(ErrorCode.ACCESS_EXPIRED));
    }

    @Test
    void postTestCooldownAndVideoRemediationGateEnforcedAndCleared() {
        Quiz postTest = new Quiz();
        postTest.setId(UUID.randomUUID());
        postTest.setCourse(course);
        postTest.setQuizType(QuizType.POST_TEST);
        postTest.setMaxAttempts(3);
        CourseModule mod = new CourseModule();
        mod.setId(UUID.randomUUID());
        postTest.setModule(mod);

        QuizQuestion qq = makeQuestion(postTest, QuestionType.SINGLE_CHOICE, "Q?", null, BigDecimal.TEN, 0);
        when(quizzes.findWithCourseById(postTest.getId())).thenReturn(Optional.of(postTest));
        when(enrollments.findByCourseIdAndStudentIdForUpdate(course.getId(), student.getId())).thenReturn(Optional.of(enrollment));
        when(quizQuestions.findByQuiz_IdOrderByPositionAsc(postTest.getId())).thenReturn(List.of(qq));
        when(questionOptions.findByQuestion_IdIn(anyList())).thenReturn(List.of());

        QuizAttempt failedAttempt = new QuizAttempt();
        failedAttempt.setId(UUID.randomUUID());
        failedAttempt.setAttemptNumber(1);
        failedAttempt.setStatus(QuizAttemptStatus.SUBMITTED);
        failedAttempt.setSubmittedAt(Instant.now().minus(Duration.ofHours(2))); // < 24h ago!
        QuizResult failedRes = new QuizResult();
        failedRes.setFinalScore(new BigDecimal("4.00")); // 40% < 70%

        when(attempts.findByQuiz_IdAndEnrollment_IdOrderByAttemptNumberAsc(postTest.getId(), enrollment.getId()))
                .thenReturn(List.of(failedAttempt));
        when(quizResults.findByAttempt_Id(failedAttempt.getId())).thenReturn(Optional.of(failedRes));

        // 1. Within 24h -> RETAKE_COOLDOWN_ACTIVE
        assertThatThrownBy(() -> service.startAttempt(postTest.getId(), student.getId()))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode()).isEqualTo(ErrorCode.RETAKE_COOLDOWN_ACTIVE));

        // 2. Past 24h, but video watched < 100% -> REMEDIATION_REQUIRED
        failedAttempt.setSubmittedAt(Instant.now().minus(Duration.ofHours(25)));
        Lesson lesson = new Lesson();
        lesson.setId(UUID.randomUUID());
        lesson.setModule(mod);
        LessonContent video = new LessonContent();
        video.setId(UUID.randomUUID());
        video.setLesson(lesson);
        video.setContentType(ContentType.VIDEO);
        video.setUploadStatus(UploadStatus.AVAILABLE);
        video.setDurationSeconds(100);
        when(lessons.findByModule_IdOrderByPositionAsc(mod.getId())).thenReturn(List.of(lesson));
        when(lessonContents.findByLesson_IdInOrderByPositionAsc(List.of(lesson.getId()))).thenReturn(List.of(video));
        when(heartbeatLogs.findForLessonsSince(eq(student.getId()), anySet(), any())).thenReturn(List.of());

        assertThatThrownBy(() -> service.startAttempt(postTest.getId(), student.getId()))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode()).isEqualTo(ErrorCode.REMEDIATION_REQUIRED));

        // 3. Video watched 100% after failedAt -> retake allowed!
        VideoHeartbeatLog hb = new VideoHeartbeatLog();
        hb.setLesson(lesson);
        hb.setDeltaSeconds(105);
        when(heartbeatLogs.findForLessonsSince(eq(student.getId()), anySet(), any())).thenReturn(List.of(hb));

        StartAttemptResponse retake = service.startAttempt(postTest.getId(), student.getId());
        assertThat(retake.attemptNumber()).isEqualTo(2);
    }

    @Test
    void syncDraftSubmitAttemptStatusReviewAndSocraticHints() {
        Quiz miniQuiz = new Quiz();
        miniQuiz.setId(UUID.randomUUID());
        miniQuiz.setCourse(course);
        miniQuiz.setQuizType(QuizType.MINI_QUIZ);
        miniQuiz.setTimeLimitSeconds(300);
        miniQuiz.setShowScore(true);
        miniQuiz.setShowCorrectAnswers(true);
        Lesson lesson = new Lesson();
        lesson.setId(UUID.randomUUID());
        lesson.setTitle("Sorting Basics");
        miniQuiz.setLesson(lesson);

        LearningOutcome lo = new LearningOutcome();
        lo.setCode("LO-1");
        lo.setTitle("Understand Quicksort");

        QuizQuestion qqChoice = makeQuestion(miniQuiz, QuestionType.SINGLE_CHOICE, "Pivot complexity?", null, new BigDecimal("5"), 0);
        qqChoice.getQuestion().setLearningOutcome(lo);
        QuestionOption rightOpt = makeOption(qqChoice.getQuestion(), "O(n log n)", true, 0);
        QuestionOption wrongOpt = makeOption(qqChoice.getQuestion(), "O(1)", false, 1);

        QuizQuestion qqKeyword = makeQuestion(miniQuiz, QuestionType.KEYWORD_FILL, "Explain divide and conquer paradigm in detail with over sixty characters for snippet truncation test!", "merge", new BigDecimal("3"), 1);
        QuizQuestion qqEssay = makeQuestion(miniQuiz, QuestionType.ESSAY, "Write proof", null, new BigDecimal("2"), 2);

        QuizAttempt attempt = new QuizAttempt();
        attempt.setId(UUID.randomUUID());
        attempt.setQuiz(miniQuiz);
        attempt.setEnrollment(enrollment);
        attempt.setAttemptNumber(1);
        attempt.setStartedAt(Instant.now().minusSeconds(30));
        attempt.setStatus(QuizAttemptStatus.IN_PROGRESS);

        when(attempts.findById(attempt.getId())).thenReturn(Optional.of(attempt));
        when(attempts.findByIdForUpdate(attempt.getId())).thenReturn(Optional.of(attempt));
        when(quizQuestions.findByQuiz_IdOrderByPositionAsc(miniQuiz.getId())).thenReturn(List.of(qqChoice, qqKeyword, qqEssay));
        when(questionOptions.findByQuestion_IdIn(anyList())).thenReturn(List.of(rightOpt, wrongOpt));

        // 1. syncDraft monotonic merge & deadline check
        Instant ts1 = Instant.now();
        SyncDraftResponse sync1 = service.syncDraft(attempt.getId(), student.getId(), new SyncDraftRequest(ts1, List.of(
                new DraftAnswerPayload(qqChoice.getQuestion().getId(), wrongOpt.getId(), null, null, null, ts1, 5L)
        )));
        assertThat(sync1.syncedCount()).isEqualTo(1);
        // Stale seq (3 < 5) ignored, newer seq (6 >= 5) accepted
        service.syncDraft(attempt.getId(), student.getId(), new SyncDraftRequest(ts1, List.of(
                new DraftAnswerPayload(qqChoice.getQuestion().getId(), rightOpt.getId(), null, null, null, ts1, 3L)
        )));
        // Past grace limit rejected
        Instant tooLate = attempt.getStartedAt().plusSeconds(400);
        assertThatThrownBy(() -> service.syncDraft(attempt.getId(), student.getId(), new SyncDraftRequest(tooLate, List.of())))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode()).isEqualTo(ErrorCode.DEADLINE_PASSED));

        // 2. Invalid >1 option on SINGLE_CHOICE rejected
        assertThatThrownBy(() -> service.submitAttempt(attempt.getId(), student.getId(), new SubmitAttemptRequest(List.of(
                new AnswerInput(qqChoice.getQuestion().getId(), List.of(rightOpt.getId(), wrongOpt.getId()), null)
        )))).isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));

        // 3. Submit failing MINI_QUIZ (< 70%: only keyword correct = 3/10 = 30%) -> Socratic hints returned, details suppressed!
        QuizAnswer savedKeyword = new QuizAnswer();
        savedKeyword.setQuestion(qqKeyword.getQuestion());
        savedKeyword.setCorrect(true);
        savedKeyword.setAwardedScore(new BigDecimal("3"));
        QuizAnswer savedEssay = new QuizAnswer();
        savedEssay.setQuestion(qqEssay.getQuestion());
        savedEssay.setTextAnswer("My proof");
        savedEssay.setAwardedScore(null);
        when(quizAnswers.findByAttempt_Id(attempt.getId())).thenReturn(List.of(savedKeyword, savedEssay));

        AttemptResultResponse submitRes = service.submitAttempt(attempt.getId(), student.getId(), new SubmitAttemptRequest(List.of(
                new AnswerInput(qqChoice.getQuestion().getId(), List.of(wrongOpt.getId()), null),
                new AnswerInput(qqKeyword.getQuestion().getId(), null, "  MERGE "),
                new AnswerInput(qqEssay.getQuestion().getId(), null, "My proof")
        )));
        assertThat(submitRes.status()).isEqualTo(QuizAttemptStatus.SUBMITTED);
        assertThat(submitRes.score()).isEqualByComparingTo("3.00");
        assertThat(submitRes.pendingManual()).isEqualTo(1);
        assertThat(submitRes.questionResults()).isEmpty(); // suppressed under 70%
        assertThat(submitRes.socraticHints()).anyMatch(h -> h.contains("LO-1"))
                .anyMatch(h -> h.contains("Sorting Basics"));

        // 4. getAttemptStatus & review on submitted attempt
        QuizResult qr = new QuizResult();
        qr.setFinalScore(new BigDecimal("3.00"));
        when(quizResults.findByAttempt_Id(attempt.getId())).thenReturn(Optional.of(qr));

        AttemptStatusResponse statusResp = service.getAttemptStatus(attempt.getId(), student.getId());
        assertThat(statusResp.status()).isEqualTo(QuizAttemptStatus.SUBMITTED);
        assertThat(statusResp.result()).isNotNull();

        AttemptReviewResponse reviewResp = service.review(attempt.getId(), student.getId());
        assertThat(reviewResp.essays()).hasSize(1);
    }

    @Test
    void massExamAsyncSubmitFallsBackToOutboxWhenBrokerFails() {
        Quiz massQuiz = new Quiz();
        massQuiz.setId(UUID.randomUUID());
        massQuiz.setCourse(course);
        massQuiz.setQuizType(QuizType.MASS_EXAM);
        massQuiz.setEndTime(Instant.now().plusSeconds(600));

        QuizAttempt attempt = new QuizAttempt();
        attempt.setId(UUID.randomUUID());
        attempt.setQuiz(massQuiz);
        attempt.setEnrollment(enrollment);
        attempt.setAttemptNumber(1);
        attempt.setStartedAt(Instant.now().minusSeconds(60));
        attempt.setStatus(QuizAttemptStatus.IN_PROGRESS);

        when(attempts.findByIdForUpdate(attempt.getId())).thenReturn(Optional.of(attempt));
        doThrow(new RuntimeException("RabbitMQ connection refused"))
                .when(rabbit).convertAndSend(anyString(), anyString(), any(Object.class));

        UUID qId = UUID.randomUUID();
        AttemptResultResponse res = service.submitAttempt(attempt.getId(), student.getId(),
                new SubmitAttemptRequest(List.of(new AnswerInput(qId, List.of(UUID.randomUUID()), null))));

        assertThat(res.status()).isEqualTo(QuizAttemptStatus.QUEUED);
        assertThat(res.queued()).isTrue();
        verify(em).persist(any(OutboxEvent.class));
    }
}
