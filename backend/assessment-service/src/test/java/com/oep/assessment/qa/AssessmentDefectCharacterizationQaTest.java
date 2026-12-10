package com.oep.assessment.qa;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.oep.assessment.dto.AttemptResultResponse;
import com.oep.assessment.dto.AttemptReviewResponse;
import com.oep.assessment.dto.SubmitAttemptRequest;
import com.oep.assessment.dto.SubmitAttemptRequest.AnswerInput;
import com.oep.assessment.repository.*;
import com.oep.assessment.service.ActiveExamLockPublisher;
import com.oep.assessment.service.ActiveExamLockService;
import com.oep.assessment.service.AuditTrail;
import com.oep.assessment.service.QuizAttemptService;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.quiz.*;
import com.oep.coremodel.enums.*;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * Defect-characterization tests for BUG-BE-ASSESS-01:
 * Documents Expected vs Actual production behavior without modifying src/main/**.
 */
class AssessmentDefectCharacterizationQaTest {

    private static final Logger log = LoggerFactory.getLogger(AssessmentDefectCharacterizationQaTest.class);

    @Test
    @SuppressWarnings("unchecked")
    void bugAssess01_massExamSubmitOmitsGraceCutoffAndSwallowsRedisDraftWriteError() {
        AuditTrail audit = mock(AuditTrail.class);
        QuizRepository quizzes = mock(QuizRepository.class);
        QuizQuestionRepository quizQuestions = mock(QuizQuestionRepository.class);
        QuestionOptionRepository questionOptions = mock(QuestionOptionRepository.class);
        QuizAttemptRepository attempts = mock(QuizAttemptRepository.class);
        QuizAnswerRepository quizAnswers = mock(QuizAnswerRepository.class);
        QuizResultRepository quizResults = mock(QuizResultRepository.class);
        EnrollmentRepository enrollments = mock(EnrollmentRepository.class);
        LessonRepository lessons = mock(LessonRepository.class);
        LessonContentRepository lessonContents = mock(LessonContentRepository.class);
        LessonProgressRepository lessonProgress = mock(LessonProgressRepository.class);
        VideoHeartbeatLogRepository heartbeatLogs = mock(VideoHeartbeatLogRepository.class);
        ActiveExamLockService activeExamLock = mock(ActiveExamLockService.class);
        ActiveExamLockPublisher activeExamLocks = mock(ActiveExamLockPublisher.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valOps);
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        RabbitTemplate rabbit = mock(RabbitTemplate.class);

        QuizAttemptService service = new QuizAttemptService(
                audit, quizzes, quizQuestions, questionOptions, attempts, quizAnswers,
                quizResults, enrollments, lessons, lessonContents, lessonProgress, heartbeatLogs,
                activeExamLock, activeExamLocks, redis, mapper, txManager);
        ReflectionTestUtils.setField(service, "rabbit", rabbit);

        Course course = new Course();
        course.setId(UUID.randomUUID());
        course.setLifecycleStatus(CourseLifecycleStatus.PUBLISHED);
        User student = new User();
        student.setId(UUID.randomUUID());
        Enrollment enrollment = new Enrollment();
        enrollment.setId(UUID.randomUUID());
        enrollment.setCourse(course);
        enrollment.setStudent(student);
        enrollment.setStatus(EnrollmentStatus.ACTIVE);

        Quiz massExam = new Quiz();
        massExam.setId(UUID.randomUUID());
        massExam.setCourse(course);
        massExam.setQuizType(QuizType.MASS_EXAM);
        // Window closed 20 minutes ago (far beyond effectiveEnd + 30s LATE_GRACE_SECONDS)
        massExam.setStartTime(Instant.now().minus(Duration.ofMinutes(80)));
        massExam.setEndTime(Instant.now().minus(Duration.ofMinutes(20)));
        massExam.setTimeLimitSeconds(3600);

        QuizAttempt attempt = new QuizAttempt();
        attempt.setId(UUID.randomUUID());
        attempt.setQuiz(massExam);
        attempt.setEnrollment(enrollment);
        attempt.setAttemptNumber(1);
        attempt.setStartedAt(Instant.now().minus(Duration.ofMinutes(80)));
        attempt.setStatus(QuizAttemptStatus.IN_PROGRESS);

        when(attempts.findByIdForUpdate(attempt.getId())).thenReturn(Optional.of(attempt));
        // Simulate Redis failure during draft write on final submit!
        doThrow(new RuntimeException("Redis connection timeout on exam:draft write"))
                .when(valOps).set(anyString(), anyString(), any(Duration.class));

        // EXPECTED:
        // 1) submitMassExamAsync should enforce effectiveEnd + LATE_GRACE_SECONDS (rejecting or marking late answers beyond grace)
        // 2) Redis draft write failure when submitting final answers should NOT silently drop answers while transitioning attempt to QUEUED
        // ACTUAL:
        // 1) submitMassExamAsync never checks effectiveEnd + LATE_GRACE_SECONDS, queuing expired answers with interactionTimestamp = now
        // 2) mergeDraftAnswers catches & logs Redis write failure and returns 202 QUEUED anyway (worker later finds 0 answers in Redis!)
        AttemptResultResponse actual = service.submitAttempt(
                attempt.getId(),
                student.getId(),
                new SubmitAttemptRequest(List.of(new AnswerInput(UUID.randomUUID(), List.of(UUID.randomUUID()), null))));

        log.info("[BUG-BE-ASSESS-01a] MASS_EXAM endTime={}, submittedAt={}, status={}, queued={} despite Redis write failure",
                massExam.getEndTime(), actual.submittedAt(), actual.status(), actual.queued());

        assertThat(actual.status()).isEqualTo(QuizAttemptStatus.QUEUED);
        assertThat(actual.queued()).isTrue();
        assertThat(attempt.getInteractionTimestamp()).isAfter(massExam.getEndTime().plusSeconds(30));
    }

    @Test
    void bugAssess01_massExamCanReleaseChecksDeadlineInsteadOfEndTimeAndPostTestReviewLeaksFeedback() {
        AuditTrail audit = mock(AuditTrail.class);
        QuizRepository quizzes = mock(QuizRepository.class);
        QuizQuestionRepository quizQuestions = mock(QuizQuestionRepository.class);
        QuestionOptionRepository questionOptions = mock(QuestionOptionRepository.class);
        QuizAttemptRepository attempts = mock(QuizAttemptRepository.class);
        QuizAnswerRepository quizAnswers = mock(QuizAnswerRepository.class);
        QuizResultRepository quizResults = mock(QuizResultRepository.class);
        EnrollmentRepository enrollments = mock(EnrollmentRepository.class);
        LessonRepository lessons = mock(LessonRepository.class);
        LessonContentRepository lessonContents = mock(LessonContentRepository.class);
        LessonProgressRepository lessonProgress = mock(LessonProgressRepository.class);
        VideoHeartbeatLogRepository heartbeatLogs = mock(VideoHeartbeatLogRepository.class);
        ActiveExamLockService activeExamLock = mock(ActiveExamLockService.class);
        ActiveExamLockPublisher activeExamLocks = mock(ActiveExamLockPublisher.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);

        QuizAttemptService service = new QuizAttemptService(
                audit, quizzes, quizQuestions, questionOptions, attempts, quizAnswers,
                quizResults, enrollments, lessons, lessonContents, lessonProgress, heartbeatLogs,
                activeExamLock, activeExamLocks, redis, mapper, txManager);

        // Part B: MASS_EXAM configured with startTime + endTime (and deadline == null)
        Quiz massExam = new Quiz();
        massExam.setQuizType(QuizType.MASS_EXAM);
        massExam.setShowCorrectAnswers(true);
        massExam.setEndTime(Instant.now().minus(Duration.ofHours(3))); // ended 3h ago
        massExam.setDeadline(null);

        Boolean released = ReflectionTestUtils.invokeMethod(
                QuizAttemptService.class,
                "canReleaseCorrectAnswers",
                massExam,
                new BigDecimal("10"),
                new BigDecimal("10"),
                1,
                Instant.now());
        log.info("[BUG-BE-ASSESS-01b] MASS_EXAM ended 3h ago with deadline=null -> canReleaseCorrectAnswers={}", released);
        // EXPECTED: true (MASS_EXAM ended 3h ago via endTime)
        // ACTUAL: false (checks quiz.getDeadline() != null instead of endTime)
        assertThat(released).isFalse();

        // Part C: POST_TEST review() leaks essay feedback while POST_TEST window (deadline) is still open!
        Course course = new Course();
        course.setId(UUID.randomUUID());
        User student = new User();
        student.setId(UUID.randomUUID());
        Enrollment enrollment = new Enrollment();
        enrollment.setId(UUID.randomUUID());
        enrollment.setCourse(course);
        enrollment.setStudent(student);

        Quiz openPostTest = new Quiz();
        openPostTest.setId(UUID.randomUUID());
        openPostTest.setCourse(course);
        openPostTest.setQuizType(QuizType.POST_TEST);
        openPostTest.setShowScore(true);
        openPostTest.setShowCorrectAnswers(true);
        openPostTest.setMaxAttempts(3);
        openPostTest.setDeadline(Instant.now().plus(Duration.ofDays(3))); // STILL OPEN for other students!

        Question essayQ = new Question();
        essayQ.setId(UUID.randomUUID());
        essayQ.setQuestionType(QuestionType.ESSAY);
        essayQ.setQuestionText("Design key-value store");
        QuizQuestion qq = new QuizQuestion();
        qq.setQuiz(openPostTest);
        qq.setQuestion(essayQ);
        qq.setPoints(BigDecimal.TEN);

        QuizAttempt attempt = new QuizAttempt();
        attempt.setId(UUID.randomUUID());
        attempt.setQuiz(openPostTest);
        attempt.setEnrollment(enrollment);
        attempt.setAttemptNumber(1);
        attempt.setStatus(QuizAttemptStatus.SUBMITTED);

        QuizResult res = new QuizResult();
        res.setAttempt(attempt);
        res.setFinalScore(new BigDecimal("8.00")); // 80% >= 70%

        QuizAnswer ans = new QuizAnswer();
        ans.setAttempt(attempt);
        ans.setQuestion(essayQ);
        ans.setTextAnswer("Consistent hashing");
        ans.setAwardedScore(new BigDecimal("8.00"));
        ans.setFeedback("MODEL RUBRIC ANSWER: Use virtual nodes + quorum R+W>N");

        when(attempts.findById(attempt.getId())).thenReturn(Optional.of(attempt));
        when(quizQuestions.findByQuiz_IdOrderByPositionAsc(openPostTest.getId())).thenReturn(List.of(qq));
        when(quizResults.findByAttempt_Id(attempt.getId())).thenReturn(Optional.of(res));
        when(quizAnswers.findByAttempt_Id(attempt.getId())).thenReturn(List.of(ans));

        AttemptReviewResponse review = service.review(attempt.getId(), student.getId());
        log.info("[BUG-BE-ASSESS-01c] POST_TEST deadline={} (open), review() returned feedback='{}'",
                openPostTest.getDeadline(), review.essays().getFirst().feedback());
        // EXPECTED: null while postTestWindowOpen == true (matching buildAttemptResultResponse)
        // ACTUAL: leaks full instructor feedback while POST_TEST window is still open!
        assertThat(review.essays().getFirst().feedback()).contains("MODEL RUBRIC ANSWER");
    }

    @Test
    @SuppressWarnings("unchecked")
    void bugAssess01_activeExamLockCamelCaseVsSnakeCaseMismatch() throws Exception {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valOps);
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        AuditTrail audit = mock(AuditTrail.class);
        QuizAttemptRepository attemptRepo = mock(QuizAttemptRepository.class);

        ActiveExamLockService lockService = new ActiveExamLockService(redis, mapper, audit, attemptRepo);
        ActiveExamLockPublisher lockPublisher = new ActiveExamLockPublisher(redis);

        UUID studentId = UUID.randomUUID();
        Course course = new Course();
        course.setId(UUID.randomUUID());
        User st = new User();
        st.setId(studentId);
        Enrollment enr = new Enrollment();
        enr.setStudent(st);

        Quiz quiz = new Quiz();
        quiz.setId(UUID.randomUUID());
        quiz.setCourse(course);
        quiz.setQuizType(QuizType.POST_TEST);
        quiz.setTimeLimitSeconds(600);

        QuizAttempt attempt = new QuizAttempt();
        attempt.setId(UUID.randomUUID());
        attempt.setQuiz(quiz);
        attempt.setEnrollment(enr);
        attempt.setStartedAt(Instant.now());

        ArgumentCaptor<String> servicePayload = ArgumentCaptor.forClass(String.class);
        lockService.writeLockAfterCommit(studentId, quiz, attempt, "dev-1");
        verify(valOps).set(eq("active_exam:" + studentId), servicePayload.capture(), any(Duration.class));

        reset(valOps);
        ArgumentCaptor<String> publisherPayload = ArgumentCaptor.forClass(String.class);
        lockPublisher.started(attempt);
        verify(valOps).set(eq("active_exam:" + studentId), publisherPayload.capture(), any(Duration.class));

        JsonNode serviceJson = mapper.readTree(servicePayload.getValue());
        JsonNode publisherJson = mapper.readTree(publisherPayload.getValue());

        log.info("[BUG-BE-ASSESS-01d] ActiveExamLockService JSON={} vs ActiveExamLockPublisher JSON={}",
                servicePayload.getValue(), publisherPayload.getValue());

        // EXPECTED: consistent snake_case contract (attempt_id, quiz_type, device_id, expires_at) per ActiveExamLock
        // ACTUAL: ActiveExamLockService emits camelCase (attemptId, quizType, deviceId, expiresAt) while ActiveExamLockPublisher emits snake_case!
        assertThat(serviceJson.has("attemptId")).isTrue();
        assertThat(serviceJson.has("attempt_id")).isFalse();
        assertThat(publisherJson.has("attempt_id")).isTrue();
        assertThat(publisherJson.has("attemptId")).isFalse();
    }
}
