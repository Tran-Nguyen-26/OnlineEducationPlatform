package com.oep.assessment.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.oep.assessment.dto.AttemptResultResponse;
import com.oep.assessment.dto.AttemptResultResponse.QuestionResult;
import com.oep.assessment.dto.AttemptStatusResponse;
import com.oep.assessment.dto.AttemptSummaryResponse;
import com.oep.assessment.dto.DraftAnswerPayload;
import com.oep.assessment.dto.StartAttemptResponse;
import com.oep.assessment.dto.StartAttemptResponse.OptionForAttempt;
import com.oep.assessment.dto.StartAttemptResponse.QuestionForAttempt;
import com.oep.assessment.dto.StudentQuizResponse;
import com.oep.assessment.dto.SubmitAttemptRequest;
import com.oep.assessment.dto.SubmitAttemptRequest.AnswerInput;
import com.oep.assessment.dto.SyncDraftRequest;
import com.oep.assessment.dto.SyncDraftResponse;
import com.oep.assessment.repository.EnrollmentRepository;
import com.oep.assessment.repository.LessonContentRepository;
import com.oep.assessment.repository.LessonProgressRepository;
import com.oep.assessment.repository.LessonRepository;
import com.oep.assessment.repository.QuestionOptionRepository;
import com.oep.assessment.repository.QuizAnswerRepository;
import com.oep.assessment.repository.QuizAttemptRepository;
import com.oep.assessment.repository.QuizQuestionRepository;
import com.oep.assessment.repository.QuizRepository;
import com.oep.assessment.repository.QuizResultRepository;
import com.oep.assessment.repository.VideoHeartbeatLogRepository;
import com.oep.coremodel.constant.MessagingConstants;
import com.oep.coremodel.entity.course.Lesson;
import com.oep.coremodel.entity.course.LessonContent;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.enrollment.VideoHeartbeatLog;
import com.oep.coremodel.entity.quiz.Question;
import com.oep.coremodel.entity.quiz.QuestionOption;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.entity.quiz.QuizAnswer;
import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.entity.quiz.QuizQuestion;
import com.oep.coremodel.entity.quiz.QuizResult;
import com.oep.coremodel.enums.ContentType;
import com.oep.coremodel.enums.EnrollmentStatus;
import com.oep.coremodel.enums.QuestionType;
import com.oep.coremodel.enums.QuizAttemptStatus;
import com.oep.coremodel.enums.QuizType;
import com.oep.coremodel.enums.UploadStatus;
import com.oep.coremodel.event.ExamSubmissionQueuedEvent;
import com.oep.coremodel.event.OutboxEvents;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/** Starts/submits quiz attempts and auto-grades choice + keyword-fill questions. */
@Slf4j
@Service
@RequiredArgsConstructor
public class QuizAttemptService {

    public static final String PREWARM_KEY_PREFIX = "exam:prewarm:";
    public static final String DRAFT_KEY_PREFIX = "exam:draft:";
    private static final Duration DRAFT_TTL = Duration.ofHours(24);
    private static final long LATE_GRACE_SECONDS = 30;
    private static final long MASS_EXAM_LATE_ENTRY_SECONDS = 15 * 60L;
    private static final Duration POST_TEST_COOLDOWN = Duration.ofHours(24);

    private final AuditTrail audit;
    private final QuizRepository quizzes;
    private final QuizQuestionRepository quizQuestions;
    private final QuestionOptionRepository questionOptions;
    private final QuizAttemptRepository attempts;
    private final QuizAnswerRepository quizAnswers;
    private final QuizResultRepository quizResults;
    private final EnrollmentRepository enrollments;
    private final LessonRepository lessons;
    private final LessonContentRepository lessonContents;
    private final LessonProgressRepository lessonProgress;
    private final VideoHeartbeatLogRepository heartbeatLogs;
    private final ActiveExamLockService activeExamLock;
    private final ActiveExamLockPublisher activeExamLocks;
    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final PlatformTransactionManager txManager;

    @PersistenceContext
    private EntityManager em;

    @Autowired(required = false)
    private RabbitTemplate rabbit;

    @Autowired(required = false)
    private io.micrometer.core.instrument.MeterRegistry meters;

    private record CachedPrewarm(String rawJson, PrewarmPublicPayload payload) {}

    private final ConcurrentHashMap<UUID, CachedPrewarm> prewarmLocalCache = new ConcurrentHashMap<>();

    @Transactional(readOnly = true)
    public List<StudentQuizResponse> listForCourse(UUID courseId, UUID studentId) {
        Enrollment enrollment = requireReadableEnrollment(courseId, studentId);
        return quizzes.findByCourse_IdOrderByCreatedAtDesc(courseId).stream()
                .map(quiz -> toResponse(quiz, enrollment))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<AttemptSummaryResponse> listMyAttempts(UUID quizId, UUID studentId) {
        Quiz quiz = findQuiz(quizId);
        Enrollment enrollment = requireReadableEnrollment(quiz.getCourse().getId(), studentId);
        boolean showScore = Boolean.TRUE.equals(quiz.getShowScore());
        return attempts.findByQuiz_IdAndEnrollment_IdOrderByAttemptNumberAsc(quizId, enrollment.getId()).stream()
                .map(a -> new AttemptSummaryResponse(a.getId(), a.getAttemptNumber(), a.getStatus(), a.getSubmittedAt(),
                        showScore ? quizResults.findByAttempt_Id(a.getId()).map(QuizResult::getFinalScore).orElse(null) : null,
                        quizAnswers.hasPendingEssay(a.getId())))
                .toList();
    }

    public StartAttemptResponse startAttempt(UUID quizId, UUID studentId) {
        return startAttempt(quizId, studentId, "default-device", false, null, null);
    }

    private record StartTxOutcome(
            StartAttemptResponse directResponse,
            UUID attemptId,
            int attemptNumber,
            Instant startedAt,
            String snapshotPayload,
            QuizType quizType,
            Integer timeLimitSeconds,
            Instant endTime,
            Instant deadline,
            Instant now,
            boolean resumed) {}

    public StartAttemptResponse startAttempt(
            UUID quizId,
            UUID studentId,
            String deviceId,
            boolean confirmHandover,
            String ipAddress,
            String userAgent) {
        String effectiveDeviceId = (deviceId == null || deviceId.isBlank()) ? "default-device" : deviceId.trim();
        PrewarmPublicPayload prewarm = readPrewarmCache(quizId);

        StartTxOutcome outcome = new TransactionTemplate(txManager).execute(status -> {
            Quiz quiz = quizzes.findWithCourseById(quizId)
                    .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Quiz not found"));
            Instant now = Instant.now();
            Enrollment enrollment = enrollments.findByCourseIdAndStudentIdForUpdate(quiz.getCourse().getId(), studentId)
                    .orElseThrow(() -> new BusinessException(ErrorCode.NOT_ENROLLED, "Not enrolled in this course"));
            if (enrollment.getStatus() != EnrollmentStatus.ACTIVE && enrollment.getStatus() != EnrollmentStatus.ARCHIVED_STATIC) {
                throw new BusinessException(ErrorCode.NOT_ENROLLED, "Enrollment is not active");
            }
            if (enrollment.isEffectivelyArchived(now) && quiz.getQuizType() != QuizType.MINI_QUIZ) {
                throw new BusinessException(ErrorCode.ACCESS_EXPIRED,
                        "Thời hạn truy cập khóa học đã kết thúc — chỉ có thể làm Mini Quiz ôn tập");
            }
            if (quiz.isLocked()) {
                throw new BusinessException(ErrorCode.QUIZ_LOCKED, "Quiz is locked");
            }
            if (quiz.getQuizType() == QuizType.MASS_EXAM && quiz.getStartTime() != null && now.isBefore(quiz.getStartTime())) {
                throw new BusinessException(ErrorCode.EXAM_NOT_STARTED, "Kỳ thi chưa đến giờ mở");
            }
            if (quiz.getDeadline() != null && now.isAfter(quiz.getDeadline())) {
                throw new BusinessException(ErrorCode.DEADLINE_PASSED, "Quiz deadline has passed");
            }
            CoursePhaseGuard.requireOpen(quiz.getCourse());

            List<QuizQuestion> dbPool = null;
            if (prewarm == null) {
                dbPool = quizQuestions.findByQuiz_IdOrderByPositionAsc(quizId);
                if (dbPool.isEmpty()) {
                    throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Bài kiểm tra chưa có câu hỏi nào");
                }
            }

            List<QuizAttempt> existing = attempts.findByQuiz_IdAndEnrollment_IdOrderByAttemptNumberAsc(quizId, enrollment.getId());
            Optional<QuizAttempt> inProgress = existing.stream()
                    .filter(a -> a.getStatus() == QuizAttemptStatus.IN_PROGRESS)
                    .findFirst();

            if (inProgress.isPresent()) {
                QuizAttempt current = inProgress.get();
                if (isExpired(current, quiz, now)) {
                    autoTimeoutExpiredAttempt(current, quiz);
                } else {
                    if (quiz.getQuizType() == QuizType.MASS_EXAM && quiz.getEndTime() != null && !now.isBefore(quiz.getEndTime())) {
                        throw new BusinessException(ErrorCode.DEADLINE_PASSED, "Kỳ thi đã kết thúc");
                    }
                    if (requiresExamLock(quiz)) {
                        activeExamLock.verifyDeviceAccessBeforeStart(studentId, effectiveDeviceId, confirmHandover, ipAddress, userAgent);
                        activeExamLock.writeLockAfterCommit(studentId, quiz, current, effectiveDeviceId);
                    } else {
                        activeExamLocks.started(current);
                    }
                    if (prewarm != null) {
                        return new StartTxOutcome(
                                null, current.getId(), current.getAttemptNumber(), current.getStartedAt(),
                                current.getSnapshotPayload(), quiz.getQuizType(), quiz.getTimeLimitSeconds(),
                                quiz.getEndTime(), quiz.getDeadline(), now, true);
                    }
                    return new StartTxOutcome(
                            buildStartResponse(current, questionsFor(current, dbPool), quiz, now, true),
                            null, 0, null, null, null, null, null, null, null, true);
                }
            }

            if (quiz.getQuizType() == QuizType.MASS_EXAM) {
                if (quiz.getStartTime() != null && now.isAfter(quiz.getStartTime().plusSeconds(MASS_EXAM_LATE_ENTRY_SECONDS))) {
                    throw new BusinessException(ErrorCode.EXAM_LATE_ENTRY_CLOSED, "Đã quá thời hạn 15 phút vào phòng thi");
                }
                if (quiz.getEndTime() != null && !now.isBefore(quiz.getEndTime())) {
                    throw new BusinessException(ErrorCode.DEADLINE_PASSED, "Kỳ thi đã kết thúc");
                }
            }

            if (quiz.getQuizType() != QuizType.MINI_QUIZ) {
                int effectiveMax = effectiveMaxAttempts(quiz);
                if (existing.size() >= effectiveMax) {
                    throw new BusinessException(ErrorCode.ATTEMPT_LIMIT_REACHED, "No attempts left for this quiz");
                }
            }

            if (quiz.getQuizType() == QuizType.POST_TEST) {
                BigDecimal maxScore = prewarm != null
                        ? prewarm.questions().stream().map(PrewarmPublicPayload.PrewarmQuestion::points)
                                .reduce(BigDecimal.ZERO, BigDecimal::add)
                        : dbPool.stream().map(QuizQuestion::getPoints).reduce(BigDecimal.ZERO, BigDecimal::add);
                PostTestGate gate = evaluatePostTestGate(quiz, enrollment, existing, maxScore, now);
                if (gate.cooldownActive()) {
                    throw new BusinessException(ErrorCode.RETAKE_COOLDOWN_ACTIVE,
                            "Bạn cần chờ đủ 24 giờ kể từ lần thi trước để làm lại bài kiểm tra");
                }
                if (gate.remediationRequired()) {
                    throw new BusinessException(ErrorCode.REMEDIATION_REQUIRED,
                            "Bạn cần xem lại 100% video bài giảng trước khi làm lại bài kiểm tra");
                }
            }

            if (requiresExamLock(quiz)) {
                activeExamLock.verifyDeviceAccessBeforeStart(studentId, effectiveDeviceId, confirmHandover, ipAddress, userAgent);
            }

            QuizAttempt attempt = new QuizAttempt();
            attempt.setQuiz(quiz);
            attempt.setEnrollment(enrollment);
            attempt.setAttemptNumber(existing.size() + 1);
            attempt.setStartedAt(now);

            if (prewarm != null) {
                List<PrewarmPublicPayload.PrewarmQuestion> drawn = drawFromPrewarm(prewarm);
                attempt.setSnapshotPayload(toSnapshotJsonFromPrewarm(drawn, prewarm));
                attempt = attempts.save(attempt);
                if (requiresExamLock(quiz)) {
                    activeExamLock.writeLockAfterCommit(studentId, quiz, attempt, effectiveDeviceId);
                } else {
                    activeExamLocks.started(attempt);
                }
                return new StartTxOutcome(
                        null, attempt.getId(), attempt.getAttemptNumber(), attempt.getStartedAt(),
                        attempt.getSnapshotPayload(), quiz.getQuizType(), quiz.getTimeLimitSeconds(),
                        quiz.getEndTime(), quiz.getDeadline(), now, false);
            }

            List<QuizQuestion> drawn = draw(quiz, dbPool);
            attempt.setSnapshotPayload(toSnapshotJson(drawn, dbPool, quiz));
            attempt = attempts.save(attempt);
            if (requiresExamLock(quiz)) {
                activeExamLock.writeLockAfterCommit(studentId, quiz, attempt, effectiveDeviceId);
            } else {
                activeExamLocks.started(attempt);
            }
            return new StartTxOutcome(
                    buildStartResponse(attempt, drawn, quiz, now, false),
                    null, 0, null, null, null, null, null, null, null, false);
        });

        if (outcome == null) {
            throw new IllegalStateException("Attempt transaction did not return an outcome");
        }
        if (outcome.directResponse() != null) {
            return outcome.directResponse();
        }
        return buildStartResponseFromPrewarm(outcome, prewarm);
    }

    @Transactional
    public SyncDraftResponse syncDraft(UUID attemptId, UUID studentId, SyncDraftRequest request) {
        QuizAttempt attempt = attempts.findById(attemptId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Attempt not found"));
        if (!attempt.getEnrollment().getStudent().getId().equals(studentId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "This attempt does not belong to you");
        }
        if (attempt.getStatus() != QuizAttemptStatus.IN_PROGRESS) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Attempt is no longer in progress");
        }
        Quiz quiz = attempt.getQuiz();
        Instant now = Instant.now();
        Instant interactionTs = request != null && request.interactionTimestamp() != null
                ? request.interactionTimestamp()
                : now;
        Instant effectiveEnd = computeEffectiveEnd(quiz, attempt);
        if (effectiveEnd != null) {
            Instant cutoff = quiz.getQuizType() == QuizType.MASS_EXAM
                    ? effectiveEnd
                    : effectiveEnd.plusSeconds(LATE_GRACE_SECONDS);
            if (interactionTs.isAfter(cutoff)) {
                throw new BusinessException(ErrorCode.DEADLINE_PASSED, "Đã quá thời gian làm bài");
            }
            if (request != null && request.answers() != null) {
                for (DraftAnswerPayload ans : request.answers()) {
                    if (ans.interactionTimestamp() != null && ans.interactionTimestamp().isAfter(cutoff)) {
                        throw new BusinessException(ErrorCode.DEADLINE_PASSED, "Đã quá thời gian làm bài");
                    }
                }
            }
        }

        Map<UUID, DraftAnswerPayload> merged = mergeDraftAnswers(attemptId,
                request == null ? List.of() : request.answers(), interactionTs);
        if (attempt.getInteractionTimestamp() == null || interactionTs.isAfter(attempt.getInteractionTimestamp())) {
            attempt.setInteractionTimestamp(interactionTs);
            attempts.save(attempt);
        }
        return new SyncDraftResponse(attemptId, merged.size(), now);
    }

    @Transactional(readOnly = true)
    public AttemptStatusResponse getAttemptStatus(UUID attemptId, UUID studentId) {
        QuizAttempt attempt = attempts.findById(attemptId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Attempt not found"));
        if (!attempt.getEnrollment().getStudent().getId().equals(studentId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "This attempt does not belong to you");
        }
        QuizAttemptStatus status = attempt.getStatus();
        if (status == QuizAttemptStatus.IN_PROGRESS || status == QuizAttemptStatus.QUEUED) {
            return new AttemptStatusResponse(attemptId, status, null);
        }
        Quiz quiz = attempt.getQuiz();
        List<QuizQuestion> pool = quizQuestions.findByQuiz_IdOrderByPositionAsc(quiz.getId());
        List<QuizQuestion> questions = questionsFor(attempt, pool);
        Map<UUID, QuizAnswer> answersByQ = quizAnswers.findByAttempt_Id(attemptId).stream()
                .collect(Collectors.toMap(a -> a.getQuestion().getId(), a -> a, (a, b) -> a));

        List<QuestionResult> questionResults = new ArrayList<>();
        int pendingManual = 0;
        for (QuizQuestion qq : questions) {
            QuizAnswer ans = answersByQ.get(qq.getQuestion().getId());
            if (qq.getQuestion().getQuestionType() == QuestionType.ESSAY && (ans == null || ans.getAwardedScore() == null)) {
                pendingManual++;
            }
            if (ans != null) {
                questionResults.add(new QuestionResult(qq.getQuestion().getId(), ans.getCorrect(), ans.getAwardedScore()));
            }
        }
        BigDecimal total = quizResults.findByAttempt_Id(attemptId).map(QuizResult::getFinalScore).orElse(BigDecimal.ZERO);
        AttemptResultResponse result = buildAttemptResultResponse(
                attempt, quiz, questions, total, questionResults, pendingManual, false);
        return new AttemptStatusResponse(attemptId, status, result);
    }

    private boolean isExpired(QuizAttempt attempt, Quiz quiz, Instant now) {
        if (quiz.getQuizType() == QuizType.MASS_EXAM) {
            Instant exp = ActiveExamLockService.computeExpiresAt(quiz, attempt);
            return exp != null && now.isAfter(exp);
        }
        return quiz.getTimeLimitSeconds() != null
                && now.isAfter(attempt.getStartedAt().plusSeconds(quiz.getTimeLimitSeconds() + LATE_GRACE_SECONDS));
    }

    private void autoTimeoutExpiredAttempt(QuizAttempt attempt, Quiz quiz) {
        attempt.setStatus(QuizAttemptStatus.TIMED_OUT);
        attempt.setSubmittedAt(Instant.now());
        attempts.save(attempt);
        QuizResult r = quizResults.findByAttempt_Id(attempt.getId()).orElseGet(() -> {
            QuizResult nr = new QuizResult();
            nr.setAttempt(attempt);
            return nr;
        });
        r.setAutoScore(BigDecimal.ZERO);
        r.setFinalScore(BigDecimal.ZERO);
        quizResults.save(r);
        if (requiresExamLock(quiz)) {
            activeExamLock.releaseAfterCommit(attempt.getEnrollment().getStudent().getId(), attempt.getId());
        } else {
            activeExamLocks.closed(attempt);
        }
    }

    @Transactional
    public AttemptResultResponse submitAttempt(UUID attemptId, UUID studentId, SubmitAttemptRequest request) {
        QuizAttempt attempt = attempts.findByIdForUpdate(attemptId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Attempt not found"));
        if (!attempt.getEnrollment().getStudent().getId().equals(studentId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "This attempt does not belong to you");
        }
        Enrollment enrollment = attempt.getEnrollment();
        if (enrollment.getStatus() != EnrollmentStatus.ACTIVE && enrollment.getStatus() != EnrollmentStatus.ARCHIVED_STATIC) {
            throw new BusinessException(ErrorCode.NOT_ENROLLED, "Enrollment is not active");
        }
        Quiz quiz = attempt.getQuiz();
        Instant now = Instant.now();
        if (enrollment.isEffectivelyArchived(now) && quiz.getQuizType() != QuizType.MINI_QUIZ) {
            throw new BusinessException(ErrorCode.ACCESS_EXPIRED,
                    "Thời hạn truy cập khóa học đã kết thúc — chỉ có thể làm Mini Quiz ôn tập");
        }
        if (attempt.getStatus() != QuizAttemptStatus.IN_PROGRESS) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Attempt was already submitted");
        }
        if (quiz.isLocked()) {
            throw new BusinessException(ErrorCode.QUIZ_LOCKED, "Quiz is locked");
        }
        CoursePhaseGuard.requireOpen(quiz.getCourse());

        if (quiz.getQuizType() == QuizType.MASS_EXAM) {
            return submitMassExamAsync(attempt, quiz, enrollment, studentId, request, now);
        }

        List<QuizQuestion> pool = quizQuestions.findByQuiz_IdOrderByPositionAsc(quiz.getId());
        List<QuizQuestion> questions = questionsFor(attempt, pool);
        List<UUID> questionIds = questions.stream().map(qq -> qq.getQuestion().getId()).toList();
        Map<UUID, List<QuestionOption>> optionsByQuestion = questionOptions.findByQuestion_IdIn(questionIds).stream()
                .collect(Collectors.groupingBy(o -> o.getQuestion().getId()));
        Map<UUID, AnswerInput> answerByQuestion = request.answers() == null ? Map.of()
                : request.answers().stream().collect(Collectors.toMap(AnswerInput::questionId, a -> a, (a, b) -> a));

        boolean lateBeyondGrace = quiz.getTimeLimitSeconds() != null
                && now.isAfter(attempt.getStartedAt().plusSeconds(quiz.getTimeLimitSeconds() + LATE_GRACE_SECONDS));
        List<QuestionResult> questionResults = new ArrayList<>();
        int pendingManual = 0;

        for (QuizQuestion qq : questions) {
            Question question = qq.getQuestion();
            AnswerInput input = answerByQuestion.get(question.getId());
            Boolean correct;
            BigDecimal awarded;
            String selectedJson = null;
            String textAnswer = input == null ? null : input.textAnswer();

            if (lateBeyondGrace) {
                correct = false;
                awarded = BigDecimal.ZERO;
                if (question.getQuestionType() != QuestionType.ESSAY && question.getQuestionType() != QuestionType.KEYWORD_FILL) {
                    selectedJson = toJson(input == null || input.selectedOptionIds() == null ? List.of() : input.selectedOptionIds());
                }
            } else if (question.getQuestionType() == QuestionType.ESSAY) {
                correct = null;
                awarded = null;
                pendingManual++;
            } else if (question.getQuestionType() == QuestionType.KEYWORD_FILL) {
                String expected = question.getKeywordAnswer() == null ? "" : question.getKeywordAnswer().trim();
                String actual = textAnswer == null ? "" : textAnswer.trim();
                correct = !expected.isEmpty() && expected.equalsIgnoreCase(actual);
                awarded = correct ? qq.getPoints() : BigDecimal.ZERO;
            } else {
                List<UUID> selected = input == null || input.selectedOptionIds() == null ? List.of()
                        : input.selectedOptionIds().stream().filter(Objects::nonNull).toList();
                List<QuestionOption> validOptions = optionsByQuestion.getOrDefault(question.getId(), List.of());
                Set<UUID> validIds = validOptions.stream().map(QuestionOption::getId).collect(Collectors.toSet());
                if (!validIds.containsAll(selected)) {
                    throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Lựa chọn không thuộc câu hỏi này");
                }
                if ((question.getQuestionType() == QuestionType.SINGLE_CHOICE || question.getQuestionType() == QuestionType.TRUE_FALSE)
                        && selected.size() > 1) {
                    throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Câu hỏi một lựa chọn chỉ cho phép chọn tối đa 1 đáp án");
                }
                Set<UUID> correctIds = validOptions.stream()
                        .filter(QuestionOption::isCorrect).map(QuestionOption::getId).collect(Collectors.toSet());
                correct = !selected.isEmpty() && new HashSet<>(selected).equals(correctIds);
                selectedJson = toJson(selected);
                awarded = correct ? qq.getPoints() : BigDecimal.ZERO;
            }

            QuizAnswer answerEntity = new QuizAnswer();
            answerEntity.setAttempt(attempt);
            answerEntity.setQuestion(question);
            answerEntity.setSelectedOptionData(selectedJson);
            if (question.getQuestionType() == QuestionType.SINGLE_CHOICE
                    || question.getQuestionType() == QuestionType.MULTIPLE_CHOICE
                    || question.getQuestionType() == QuestionType.TRUE_FALSE) {
                answerEntity.setReviewSnapshotHash(
                        com.oep.coremodel.quiz.QuizReviewFingerprint.of(question,
                                optionsByQuestion.getOrDefault(question.getId(), List.of())));
            }
            answerEntity.setTextAnswer(textAnswer);
            answerEntity.setCorrect(correct);
            answerEntity.setAwardedScore(awarded);
            quizAnswers.save(answerEntity);

            questionResults.add(new QuestionResult(question.getId(), correct, awarded));
        }
        quizAnswers.flush();

        boolean timedOut = quiz.getTimeLimitSeconds() != null
                && now.isAfter(attempt.getStartedAt().plusSeconds(quiz.getTimeLimitSeconds()));
        attempt.setStatus(timedOut ? QuizAttemptStatus.TIMED_OUT : QuizAttemptStatus.SUBMITTED);
        attempt.setSubmittedAt(now);
        attempts.save(attempt);

        QuizResult result = quizResults.findByAttempt_Id(attempt.getId()).orElseGet(() -> {
            QuizResult r = new QuizResult();
            r.setAttempt(attempt);
            return r;
        });
        BigDecimal total = recomputeScore(attempt, pool);
        result.setAutoScore(total);
        result.setFinalScore(total);
        quizResults.save(result);

        if (meters != null) {
            meters.counter("oep.quiz.submitted").increment();
        }
        audit.record(studentId, "QUIZ_SUBMIT", "QUIZ_ATTEMPT", attempt.getId(), Map.of("quizId", String.valueOf(quiz.getId())));
        if (requiresExamLock(quiz)) {
            activeExamLock.releaseAfterCommit(studentId, attempt.getId());
        } else {
            activeExamLocks.closed(attempt);
        }
        return buildAttemptResultResponse(attempt, quiz, questions, total, questionResults, pendingManual, false);
    }

    private AttemptResultResponse submitMassExamAsync(
            QuizAttempt attempt,
            Quiz quiz,
            Enrollment enrollment,
            UUID studentId,
            SubmitAttemptRequest request,
            Instant now) {
        Instant effectiveEnd = computeEffectiveEnd(quiz, attempt);
        if (effectiveEnd != null && now.isAfter(effectiveEnd.plusSeconds(LATE_GRACE_SECONDS))) {
            throw new BusinessException(ErrorCode.DEADLINE_PASSED, "Đã quá cửa sổ ân hạn nộp bài thi");
        }
        Instant recordedInteraction = (effectiveEnd != null && now.isAfter(effectiveEnd)) ? effectiveEnd : now;
        if (request != null && request.answers() != null && !request.answers().isEmpty()) {
            long submitSeq = Math.max(now.toEpochMilli(), System.currentTimeMillis());
            List<DraftAnswerPayload> payloads = request.answers().stream()
                    .map(a -> new DraftAnswerPayload(
                            a.questionId(),
                            null,
                            a.selectedOptionIds(),
                            a.textAnswer(),
                            null,
                            recordedInteraction,
                            submitSeq))
                    .toList();
            boolean redisOk = mergeDraftAnswersWithStatus(attempt.getId(), payloads, recordedInteraction);
            if (!redisOk) {
                persistSubmitAnswersFallback(attempt, quiz, request.answers(), recordedInteraction);
            }
        }

        attempt.setStatus(QuizAttemptStatus.QUEUED);
        attempt.setQueuedAt(now);
        attempt.setSubmittedAt(now);
        if (attempt.getInteractionTimestamp() == null || recordedInteraction.isAfter(attempt.getInteractionTimestamp())) {
            attempt.setInteractionTimestamp(recordedInteraction);
        }
        attempts.save(attempt);

        if (meters != null) {
            meters.counter("oep.quiz.submitted").increment();
        }
        audit.record(studentId, "QUIZ_SUBMIT_QUEUED", "QUIZ_ATTEMPT", attempt.getId(),
                Map.of("quizId", String.valueOf(quiz.getId())));
        if (requiresExamLock(quiz)) {
            activeExamLock.releaseAfterCommit(studentId, attempt.getId());
        } else {
            activeExamLocks.closed(attempt);
        }

        ExamSubmissionQueuedEvent event = new ExamSubmissionQueuedEvent(
                attempt.getId(),
                quiz.getId(),
                enrollment.getId(),
                now,
                attempt.getInteractionTimestamp(),
                false);
        publishExamSubmissionAfterCommit(event);

        return new AttemptResultResponse(
                attempt.getId(),
                attempt.getAttemptNumber(),
                QuizAttemptStatus.QUEUED,
                now,
                null,
                List.of(),
                0,
                true,
                null);
    }

    private void publishExamSubmissionAfterCommit(ExamSubmissionQueuedEvent event) {
        Runnable publishAction = () -> {
            try {
                if (rabbit == null) {
                    throw new IllegalStateException("RabbitTemplate unavailable");
                }
                rabbit.convertAndSend(MessagingConstants.EXCHANGE, MessagingConstants.RK_EXAM_SUBMISSION, event);
            } catch (Exception ex) {
                log.warn("Broker publish failed for exam submission attempt {}, falling back to outbox: {}",
                        event.attemptId(), ex.getMessage());
                TransactionTemplate requiresNew = new TransactionTemplate(txManager);
                requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                requiresNew.executeWithoutResult(s -> em.persist(OutboxEvents.examSubmission(event, objectMapper)));
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    publishAction.run();
                }
            });
        } else {
            publishAction.run();
        }
    }

    private AttemptResultResponse buildAttemptResultResponse(
            QuizAttempt attempt,
            Quiz quiz,
            List<QuizQuestion> questions,
            BigDecimal total,
            List<QuestionResult> questionResults,
            int pendingManual,
            boolean queued) {
        BigDecimal shownScore = Boolean.TRUE.equals(quiz.getShowScore()) ? total : null;
        BigDecimal maxScore = maxScoreFor(attempt, questions);
        boolean failedUnder70 = maxScore.signum() > 0 && isUnder70Percent(total, maxScore);
        boolean suppressForMiniQuiz = quiz.getQuizType() == QuizType.MINI_QUIZ && failedUnder70;
        Instant now = Instant.now();
        boolean postTestWindowOpen = isPostTestWindowOpen(quiz, now);
        boolean showDetails = canReleaseCorrectAnswers(quiz, total, maxScore, attempt.getAttemptNumber(), now)
                && !postTestWindowOpen;
        List<QuestionResult> shownDetails = showDetails ? questionResults : List.of();
        List<String> socraticHints = suppressForMiniQuiz ? buildSocraticHints(quiz, questions, questionResults) : null;
        return new AttemptResultResponse(
                attempt.getId(),
                attempt.getAttemptNumber(),
                attempt.getStatus(),
                attempt.getSubmittedAt(),
                shownScore,
                shownDetails,
                pendingManual,
                queued,
                socraticHints);
    }

    private List<String> buildSocraticHints(
            Quiz quiz,
            List<QuizQuestion> questions,
            List<QuestionResult> questionResults) {
        Map<UUID, QuestionResult> byQ = questionResults.stream()
                .collect(Collectors.toMap(QuestionResult::questionId, r -> r, (a, b) -> a));
        Set<String> hints = new LinkedHashSet<>();

        for (int i = 0; i < questions.size(); i++) {
            QuizQuestion qq = questions.get(i);
            Question q = qq.getQuestion();
            QuestionResult qr = byQ.get(q.getId());
            if (qr != null && Boolean.TRUE.equals(qr.correct())) {
                continue;
            }
            if (q.getLearningOutcome() != null) {
                String loCode = q.getLearningOutcome().getCode();
                String loTitle = q.getLearningOutcome().getTitle();
                hints.add("Ôn tập mục tiêu học tập "
                        + (loCode != null ? loCode + ": " : "")
                        + loTitle);
            } else {
                String text = q.getQuestionText() == null ? "" : q.getQuestionText().trim();
                String snippet = text.length() > 60 ? text.substring(0, 60) + "..." : text;
                hints.add("Câu " + (i + 1) + ": Hãy xem lại khái niệm liên quan đến \"" + snippet + "\" trước khi thử lại.");
            }
        }
        if (quiz.getLesson() != null) {
            hints.add("Gợi ý: Đọc lại tài liệu và hỏi AI Tutor trong bài học \"" + quiz.getLesson().getTitle() + "\".");
        } else if (quiz.getModule() != null) {
            hints.add("Gợi ý: Xem lại nội dung chương \"" + quiz.getModule().getTitle() + "\" và trao đổi với AI Tutor.");
        }
        if (hints.isEmpty()) {
            hints.add("Hãy xem lại các nội dung trọng tâm của bài học và hỏi AI Tutor để được hướng dẫn từng bước.");
        }
        return List.copyOf(hints);
    }

    private BigDecimal maxScoreFor(QuizAttempt attempt, List<QuizQuestion> drawnOrPool) {
        AttemptSnapshot snap = parseSnapshot(attempt.getSnapshotPayload());
        if (snap != null && snap.poolMax() != null && snap.poolMax().signum() > 0) {
            return snap.poolMax();
        }
        return drawnOrPool.stream().map(QuizQuestion::getPoints).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static boolean isUnder70Percent(BigDecimal score, BigDecimal maxScore) {
        if (score == null || maxScore == null || maxScore.signum() <= 0) {
            return false;
        }
        return score.multiply(BigDecimal.valueOf(100))
                .divide(maxScore, 2, RoundingMode.HALF_UP)
                .compareTo(BigDecimal.valueOf(70)) < 0;
    }

    private record PostTestGate(boolean cooldownActive, boolean remediationRequired, Integer remediationVideoPercent, Instant cooldownUntil) {}

    private PostTestGate evaluatePostTestGate(
            Quiz quiz,
            Enrollment enrollment,
            List<QuizAttempt> existing,
            BigDecimal maxScore,
            Instant now) {
        if (quiz.getQuizType() != QuizType.POST_TEST || maxScore.signum() <= 0) {
            return new PostTestGate(false, false, null, null);
        }
        if (existing.size() >= effectiveMaxAttempts(quiz)) {
            return new PostTestGate(false, false, null, null);
        }
        Optional<QuizAttempt> latestFinishedOpt = existing.stream()
                .filter(a -> a.getStatus() != QuizAttemptStatus.IN_PROGRESS && a.getStatus() != QuizAttemptStatus.QUEUED)
                .max(Comparator.comparingInt(QuizAttempt::getAttemptNumber));
        if (latestFinishedOpt.isEmpty()) {
            return new PostTestGate(false, false, null, null);
        }
        QuizAttempt latestFinished = latestFinishedOpt.get();
        BigDecimal latestScore = quizResults.findByAttempt_Id(latestFinished.getId())
                .map(QuizResult::getFinalScore)
                .orElse(BigDecimal.ZERO);
        if (!isUnder70Percent(latestScore, maxScore)) {
            return new PostTestGate(false, false, null, null);
        }
        Instant failedAt = latestFinished.getSubmittedAt() != null
                ? latestFinished.getSubmittedAt()
                : latestFinished.getStartedAt();
        if (failedAt == null) {
            failedAt = now;
        }
        Instant cooldownUntil = failedAt.plus(POST_TEST_COOLDOWN);
        boolean cooldownActive = now.isBefore(cooldownUntil);

        int videoPercent = computeRemediationVideoPercent(quiz, enrollment, failedAt);
        boolean remediationRequired = videoPercent < 100;
        return new PostTestGate(cooldownActive, remediationRequired, videoPercent, cooldownActive ? cooldownUntil : null);
    }

    private int computeRemediationVideoPercent(Quiz quiz, Enrollment enrollment, Instant failedAt) {
        UUID moduleId = quiz.getModule() != null ? quiz.getModule().getId()
                : (quiz.getLesson() != null && quiz.getLesson().getModule() != null
                ? quiz.getLesson().getModule().getId()
                : null);
        List<Lesson> targetLessons = moduleId != null
                ? lessons.findByModule_IdOrderByPositionAsc(moduleId)
                : lessons.findByModule_Course_Id(quiz.getCourse().getId());
        if (targetLessons.isEmpty()) {
            return 100;
        }
        List<UUID> lessonIds = targetLessons.stream().map(Lesson::getId).toList();
        List<LessonContent> videoContents = lessonContents.findByLesson_IdInOrderByPositionAsc(lessonIds).stream()
                .filter(c -> c.getContentType() == ContentType.VIDEO && c.getUploadStatus() == UploadStatus.AVAILABLE)
                .toList();
        if (videoContents.isEmpty()) {
            return 100;
        }
        Map<UUID, Long> durationByLesson = new HashMap<>();
        for (LessonContent vc : videoContents) {
            long dur = (vc.getDurationSeconds() != null && vc.getDurationSeconds() > 0) ? vc.getDurationSeconds() : 300L;
            durationByLesson.merge(vc.getLesson().getId(), dur, Long::sum);
        }
        List<VideoHeartbeatLog> logs = heartbeatLogs.findForLessonsSince(
                enrollment.getStudent().getId(), durationByLesson.keySet(), failedAt);
        Map<UUID, Long> watchedByLesson = new HashMap<>();
        for (VideoHeartbeatLog logEntry : logs) {
            if (logEntry.getDeltaSeconds() > 0) {
                watchedByLesson.merge(logEntry.getLesson().getId(), (long) logEntry.getDeltaSeconds(), Long::sum);
            }
        }
        // Also touch lessonProgress mirror so progress rows stay pre-fetched/consistent if inspected
        lessonProgress.findByEnrollmentIdAndLessonIdIn(enrollment.getId(), durationByLesson.keySet());

        long totalDuration = 0L;
        long totalWatchedCapped = 0L;
        for (Map.Entry<UUID, Long> e : durationByLesson.entrySet()) {
            long dur = e.getValue();
            long watched = Math.min(dur, watchedByLesson.getOrDefault(e.getKey(), 0L));
            totalDuration += dur;
            totalWatchedCapped += watched;
        }
        if (totalDuration <= 0) {
            return 100;
        }
        return (int) Math.min(100L, Math.round(totalWatchedCapped * 100.0 / totalDuration));
    }

    private record SnapshotItem(UUID questionId, BigDecimal points, List<UUID> optionOrder) {}
    private record AttemptSnapshot(List<SnapshotItem> items, BigDecimal poolMax, boolean randomSubset) {}

    public record PrewarmPublicPayload(
            UUID quizId,
            UUID courseId,
            QuizType quizType,
            Integer timeLimitSeconds,
            Instant startTime,
            Instant endTime,
            boolean randomizeQuestions,
            boolean randomizeAnswers,
            Integer randomQuestionCount,
            List<PrewarmQuestion> questions) {
        public record PrewarmQuestion(
                UUID questionId,
                QuestionType questionType,
                String questionText,
                int position,
                BigDecimal points,
                List<PrewarmOption> options) {}
        public record PrewarmOption(UUID id, String optionText, int position) {}
    }

    private PrewarmPublicPayload readPrewarmCache(UUID quizId) {
        try {
            String raw = redis.opsForValue().get(PREWARM_KEY_PREFIX + quizId);
            if (raw == null || raw.isBlank()) {
                prewarmLocalCache.remove(quizId);
                return null;
            }
            CachedPrewarm cached = prewarmLocalCache.get(quizId);
            if (cached != null && raw.equals(cached.rawJson())) {
                return cached.payload();
            }
            PrewarmPublicPayload payload = objectMapper.readValue(raw, PrewarmPublicPayload.class);
            if (payload == null || payload.questions() == null || payload.questions().isEmpty()) {
                prewarmLocalCache.remove(quizId);
                return null;
            }
            if (prewarmLocalCache.size() > 64) {
                prewarmLocalCache.clear();
            }
            prewarmLocalCache.put(quizId, new CachedPrewarm(raw, payload));
            return payload;
        } catch (Exception e) {
            log.warn("Prewarm cache read failed for quiz {}: {}", quizId, e.getMessage());
            return null;
        }
    }

    private List<PrewarmPublicPayload.PrewarmQuestion> drawFromPrewarm(PrewarmPublicPayload prewarm) {
        List<PrewarmPublicPayload.PrewarmQuestion> chosen = new ArrayList<>(prewarm.questions());
        Integer n = prewarm.randomQuestionCount();
        if (n != null && n > 0 && n < chosen.size()) {
            Collections.shuffle(chosen);
            chosen = new ArrayList<>(chosen.subList(0, n));
            chosen.sort(Comparator.comparingInt(PrewarmPublicPayload.PrewarmQuestion::position));
        }
        if (prewarm.randomizeQuestions()) {
            Collections.shuffle(chosen);
        }
        return chosen;
    }

    private String toSnapshotJsonFromPrewarm(List<PrewarmPublicPayload.PrewarmQuestion> drawn, PrewarmPublicPayload prewarm) {
        List<SnapshotItem> items = new ArrayList<>();
        for (PrewarmPublicPayload.PrewarmQuestion pq : drawn) {
            List<UUID> optOrder = new ArrayList<>(pq.options().stream()
                    .sorted(Comparator.comparingInt(PrewarmPublicPayload.PrewarmOption::position))
                    .map(PrewarmPublicPayload.PrewarmOption::id)
                    .toList());
            if (prewarm.randomizeAnswers() && pq.questionType() != QuestionType.TRUE_FALSE) {
                Collections.shuffle(optOrder);
            }
            items.add(new SnapshotItem(pq.questionId(), pq.points(), optOrder));
        }
        BigDecimal poolMax = prewarm.questions().stream()
                .map(PrewarmPublicPayload.PrewarmQuestion::points)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        boolean randomSubset = prewarm.randomQuestionCount() != null
                && prewarm.randomQuestionCount() > 0
                && prewarm.randomQuestionCount() < prewarm.questions().size();
        try {
            return objectMapper.writeValueAsString(new AttemptSnapshot(items, poolMax, randomSubset));
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize attempt snapshot", e);
        }
    }

    private StartAttemptResponse buildStartResponseFromPrewarm(
            StartTxOutcome outcome,
            PrewarmPublicPayload prewarm) {
        Map<UUID, PrewarmPublicPayload.PrewarmQuestion> byId = prewarm.questions().stream()
                .collect(Collectors.toMap(PrewarmPublicPayload.PrewarmQuestion::questionId, q -> q, (a, b) -> a));
        AttemptSnapshot snap = parseSnapshot(outcome.snapshotPayload());
        List<PrewarmPublicPayload.PrewarmQuestion> ordered = snap == null ? prewarm.questions()
                : snap.items().stream().map(item -> byId.get(item.questionId())).filter(Objects::nonNull).toList();
        Map<UUID, List<UUID>> snapOrder = snap == null ? Map.of()
                : snap.items().stream().collect(Collectors.toMap(SnapshotItem::questionId, SnapshotItem::optionOrder, (a, b) -> a));

        List<QuestionForAttempt> questionDtos = new ArrayList<>();
        int index = 0;
        for (PrewarmPublicPayload.PrewarmQuestion pq : ordered) {
            Map<UUID, PrewarmPublicPayload.PrewarmOption> optById = pq.options().stream()
                    .collect(Collectors.toMap(PrewarmPublicPayload.PrewarmOption::id, o -> o, (a, b) -> a));
            List<UUID> order = snapOrder.get(pq.questionId());
            List<OptionForAttempt> options = new ArrayList<>();
            if (order != null && !order.isEmpty()) {
                int pos = 0;
                for (UUID oid : order) {
                    PrewarmPublicPayload.PrewarmOption o = optById.get(oid);
                    if (o != null) options.add(new OptionForAttempt(o.id(), o.optionText(), pos++));
                }
            } else {
                int pos = 0;
                for (PrewarmPublicPayload.PrewarmOption o : pq.options().stream()
                        .sorted(Comparator.comparingInt(PrewarmPublicPayload.PrewarmOption::position)).toList()) {
                    options.add(new OptionForAttempt(o.id(), o.optionText(), pos++));
                }
            }
            questionDtos.add(new QuestionForAttempt(
                    pq.questionId(), pq.questionType(), pq.questionText(), index++, pq.points(), options));
        }
        return assembleStartResponse(
                outcome.attemptId(),
                outcome.attemptNumber(),
                outcome.startedAt(),
                outcome.quizType(),
                outcome.timeLimitSeconds(),
                outcome.endTime(),
                outcome.deadline(),
                questionDtos,
                outcome.now(),
                outcome.resumed());
    }

    private Map<UUID, DraftAnswerPayload> readDraftMap(UUID attemptId) {
        try {
            String raw = redis.opsForValue().get(DRAFT_KEY_PREFIX + attemptId);
            if (raw == null || raw.isBlank()) {
                return new LinkedHashMap<>();
            }
            return objectMapper.readValue(raw, new TypeReference<LinkedHashMap<UUID, DraftAnswerPayload>>() {});
        } catch (Exception e) {
            log.warn("Failed to read draft cache for attempt {}: {}", attemptId, e.getMessage());
            return new LinkedHashMap<>();
        }
    }

    private Map<UUID, DraftAnswerPayload> mergeDraftAnswers(
            UUID attemptId,
            List<DraftAnswerPayload> incoming,
            Instant fallbackTs) {
        Map<UUID, DraftAnswerPayload> current = buildMergedDraftMap(attemptId, incoming, fallbackTs);
        writeDraftMapToRedis(attemptId, current);
        return current;
    }

    private boolean mergeDraftAnswersWithStatus(
            UUID attemptId,
            List<DraftAnswerPayload> incoming,
            Instant fallbackTs) {
        Map<UUID, DraftAnswerPayload> current = buildMergedDraftMap(attemptId, incoming, fallbackTs);
        return writeDraftMapToRedis(attemptId, current);
    }

    private Map<UUID, DraftAnswerPayload> buildMergedDraftMap(
            UUID attemptId,
            List<DraftAnswerPayload> incoming,
            Instant fallbackTs) {
        Map<UUID, DraftAnswerPayload> current = readDraftMap(attemptId);
        if (incoming != null) {
            for (DraftAnswerPayload item : incoming) {
                if (item == null || item.questionId() == null) {
                    continue;
                }
                DraftAnswerPayload normalized = new DraftAnswerPayload(
                        item.questionId(),
                        item.selectedOptionId(),
                        item.selectedOptionIds(),
                        item.textAnswer(),
                        item.keywordAnswer(),
                        item.interactionTimestamp() != null ? item.interactionTimestamp() : fallbackTs,
                        item.clientSeq());
                DraftAnswerPayload existing = current.get(item.questionId());
                if (existing == null || normalized.clientSeq() >= existing.clientSeq()) {
                    current.put(item.questionId(), normalized);
                }
            }
        }
        return current;
    }

    private boolean writeDraftMapToRedis(UUID attemptId, Map<UUID, DraftAnswerPayload> current) {
        try {
            redis.opsForValue().set(DRAFT_KEY_PREFIX + attemptId, objectMapper.writeValueAsString(current), DRAFT_TTL);
            return true;
        } catch (Exception e) {
            log.warn("Failed to write draft cache for attempt {}: {}", attemptId, e.getMessage());
            return false;
        }
    }

    private void persistSubmitAnswersFallback(
            QuizAttempt attempt,
            Quiz quiz,
            List<AnswerInput> inputs,
            Instant interactionTs) {
        List<QuizQuestion> pool = quizQuestions.findByQuiz_IdOrderByPositionAsc(quiz.getId());
        Map<UUID, Question> qById = pool.stream()
                .map(QuizQuestion::getQuestion)
                .collect(Collectors.toMap(Question::getId, q -> q, (a, b) -> a));
        Map<UUID, QuizAnswer> existingByQ = quizAnswers.findByAttempt_Id(attempt.getId()).stream()
                .collect(Collectors.toMap(a -> a.getQuestion().getId(), a -> a, (a, b) -> a));
        for (AnswerInput input : inputs) {
            if (input == null || input.questionId() == null) continue;
            Question q = qById.get(input.questionId());
            if (q == null) continue;
            QuizAnswer ans = existingByQ.getOrDefault(q.getId(), new QuizAnswer());
            ans.setAttempt(attempt);
            ans.setQuestion(q);
            ans.setSelectedOptionData(toJson(input.selectedOptionIds() == null ? List.of() : input.selectedOptionIds()));
            ans.setTextAnswer(input.textAnswer());
            ans.setInteractionTimestamp(interactionTs);
            quizAnswers.save(ans);
        }
        quizAnswers.flush();
    }

    private List<DraftAnswerPayload> readDraftList(UUID attemptId) {
        Map<UUID, DraftAnswerPayload> map = readDraftMap(attemptId);
        return map.isEmpty() ? List.of() : List.copyOf(map.values());
    }

    /** Questions of this attempt in the order they were drawn (immutable snapshot); legacy attempts fall back to pool. */
    List<QuizQuestion> questionsFor(QuizAttempt attempt, List<QuizQuestion> pool) {
        if (attempt.getSnapshotPayload() == null) {
            return pool;
        }
        Map<UUID, QuizQuestion> byId = pool.stream().collect(Collectors.toMap(qq -> qq.getQuestion().getId(), qq -> qq));
        AttemptSnapshot snap = parseSnapshot(attempt.getSnapshotPayload());
        if (snap != null) {
            return snap.items().stream().map(item -> byId.get(item.questionId())).filter(Objects::nonNull).toList();
        }
        try {
            List<UUID> ids = objectMapper.readValue(attempt.getSnapshotPayload(),
                    objectMapper.getTypeFactory().constructCollectionType(List.class, UUID.class));
            return ids.stream().map(byId::get).filter(Objects::nonNull).toList();
        } catch (Exception e) {
            return pool;
        }
    }

    private AttemptSnapshot parseSnapshot(String payload) {
        if (payload == null || !payload.trim().startsWith("{")) return null;
        try {
            return objectMapper.readValue(payload, AttemptSnapshot.class);
        } catch (Exception e) {
            return null;
        }
    }

    private String toSnapshotJson(List<QuizQuestion> drawn, List<QuizQuestion> pool, Quiz quiz) {
        List<UUID> qIds = drawn.stream().map(qq -> qq.getQuestion().getId()).toList();
        Map<UUID, List<QuestionOption>> optsByQ = questionOptions.findByQuestion_IdIn(qIds).stream()
                .collect(Collectors.groupingBy(o -> o.getQuestion().getId()));
        boolean shuffleOpts = Boolean.TRUE.equals(quiz.getRandomizeAnswers());
        List<SnapshotItem> items = new ArrayList<>();
        for (QuizQuestion qq : drawn) {
            List<UUID> optOrder = new ArrayList<>(optsByQ.getOrDefault(qq.getQuestion().getId(), List.of()).stream()
                    .sorted(Comparator.comparingInt(QuestionOption::getPosition))
                    .map(QuestionOption::getId).toList());
            if (shuffleOpts && qq.getQuestion().getQuestionType() != QuestionType.TRUE_FALSE) {
                Collections.shuffle(optOrder);
            }
            items.add(new SnapshotItem(qq.getQuestion().getId(), qq.getPoints(), optOrder));
        }
        BigDecimal poolMax = pool.stream().map(QuizQuestion::getPoints).reduce(BigDecimal.ZERO, BigDecimal::add);
        boolean randomSubset = quiz.getRandomQuestionCount() != null && quiz.getRandomQuestionCount() > 0
                && quiz.getRandomQuestionCount() < pool.size();
        try {
            return objectMapper.writeValueAsString(new AttemptSnapshot(items, poolMax, randomSubset));
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize attempt snapshot", e);
        }
    }

    /** Random subset when the quiz is configured to draw N questions, optionally shuffled; otherwise fixed order. */
    private List<QuizQuestion> draw(Quiz quiz, List<QuizQuestion> pool) {
        List<QuizQuestion> chosen = new ArrayList<>(pool);
        Integer n = quiz.getRandomQuestionCount();
        if (n != null && n > 0 && n < chosen.size()) {
            Collections.shuffle(chosen);
            chosen = new ArrayList<>(chosen.subList(0, n));
            chosen.sort(Comparator.comparingInt(QuizQuestion::getPosition));
        }
        if (Boolean.TRUE.equals(quiz.getRandomizeQuestions())) {
            Collections.shuffle(chosen);
        }
        return chosen;
    }

    /**
     * Sum of awarded points of the attempt's questions (pending essays count 0 until graded), scaled to the full pool's
     * maximum when only a random subset was drawn so every attempt is out of the same total.
     */
    BigDecimal recomputeScore(QuizAttempt attempt, List<QuizQuestion> pool) {
        BigDecimal earned = quizAnswers.findByAttempt_Id(attempt.getId()).stream()
                .map(a -> a.getAwardedScore() == null ? BigDecimal.ZERO : a.getAwardedScore())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        AttemptSnapshot snap = parseSnapshot(attempt.getSnapshotPayload());
        if (snap != null) {
            if (snap.randomSubset()) {
                BigDecimal drawnMax = snap.items().stream().map(SnapshotItem::points).reduce(BigDecimal.ZERO, BigDecimal::add);
                if (drawnMax.signum() > 0 && snap.poolMax().signum() > 0) {
                    earned = earned.multiply(snap.poolMax()).divide(drawnMax, 2, RoundingMode.HALF_UP);
                }
            }
            return earned.setScale(2, RoundingMode.HALF_UP);
        }
        List<QuizQuestion> drawn = questionsFor(attempt, pool);
        BigDecimal poolMax = pool.stream().map(QuizQuestion::getPoints).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal drawnMax = drawn.stream().map(QuizQuestion::getPoints).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (drawn.size() < pool.size() && drawnMax.signum() > 0) {
            earned = earned.multiply(poolMax).divide(drawnMax, 2, RoundingMode.HALF_UP);
        }
        return earned.setScale(2, RoundingMode.HALF_UP);
    }

    private StartAttemptResponse buildStartResponse(
            QuizAttempt attempt,
            List<QuizQuestion> questions,
            Quiz quiz,
            Instant now,
            boolean includeDrafts) {
        List<UUID> questionIds = questions.stream().map(qq -> qq.getQuestion().getId()).toList();
        Map<UUID, List<QuestionOption>> optionsByQuestion = questionOptions.findByQuestion_IdIn(questionIds).stream()
                .collect(Collectors.groupingBy(o -> o.getQuestion().getId()));
        AttemptSnapshot snap = parseSnapshot(attempt.getSnapshotPayload());
        Map<UUID, List<UUID>> snapOrder = snap == null ? Map.of()
                : snap.items().stream().collect(Collectors.toMap(SnapshotItem::questionId, SnapshotItem::optionOrder, (a, b) -> a));

        List<QuestionForAttempt> questionDtos = new ArrayList<>();
        int index = 0;
        for (QuizQuestion qq : questions) {
            Question question = qq.getQuestion();
            List<QuestionOption> rawOpts = optionsByQuestion.getOrDefault(question.getId(), List.of());
            Map<UUID, QuestionOption> optById = rawOpts.stream().collect(Collectors.toMap(QuestionOption::getId, o -> o));
            List<UUID> order = snapOrder.get(question.getId());
            List<OptionForAttempt> options = new ArrayList<>();
            if (order != null && !order.isEmpty()) {
                int pos = 0;
                for (UUID oid : order) {
                    QuestionOption o = optById.get(oid);
                    if (o != null) options.add(new OptionForAttempt(o.getId(), o.getOptionText(), pos++));
                }
            } else {
                int pos = 0;
                for (QuestionOption o : rawOpts.stream().sorted(Comparator.comparingInt(QuestionOption::getPosition)).toList()) {
                    options.add(new OptionForAttempt(o.getId(), o.getOptionText(), pos++));
                }
            }
            questionDtos.add(new QuestionForAttempt(question.getId(), question.getQuestionType(), question.getQuestionText(),
                    index++, qq.getPoints(), options));
        }
        return assembleStartResponse(
                attempt.getId(),
                attempt.getAttemptNumber(),
                attempt.getStartedAt(),
                quiz.getQuizType(),
                quiz.getTimeLimitSeconds(),
                quiz.getEndTime(),
                quiz.getDeadline(),
                questionDtos,
                now,
                includeDrafts);
    }

    private StartAttemptResponse assembleStartResponse(
            UUID attemptId,
            int attemptNumber,
            Instant startedAt,
            QuizType quizType,
            Integer timeLimitSeconds,
            Instant endTime,
            Instant deadline,
            List<QuestionForAttempt> questionDtos,
            Instant now,
            boolean includeDrafts) {
        Instant endsAt = computeEffectiveEnd(quizType, startedAt, timeLimitSeconds, endTime, deadline);
        long remaining = endsAt == null ? 0L : Math.max(0L, Duration.between(now, endsAt).getSeconds());
        List<DraftAnswerPayload> drafts = includeDrafts ? readDraftList(attemptId) : List.of();
        return new StartAttemptResponse(
                attemptId,
                attemptNumber,
                startedAt,
                timeLimitSeconds,
                remaining,
                questionDtos,
                quizType,
                now,
                endsAt,
                LATE_GRACE_SECONDS,
                drafts);
    }

    private Instant computeEffectiveEnd(Quiz quiz, QuizAttempt attempt) {
        return computeEffectiveEnd(
                quiz.getQuizType(),
                attempt.getStartedAt(),
                quiz.getTimeLimitSeconds(),
                quiz.getEndTime(),
                quiz.getDeadline());
    }

    private Instant computeEffectiveEnd(
            QuizType quizType,
            Instant attemptStartedAt,
            Integer timeLimitSeconds,
            Instant endTime,
            Instant deadline) {
        Instant startedAt = attemptStartedAt != null ? attemptStartedAt : Instant.now();
        if (quizType == QuizType.MASS_EXAM) {
            Instant end = endTime;
            if (timeLimitSeconds != null) {
                Instant byLimit = startedAt.plusSeconds(timeLimitSeconds);
                end = (end == null || byLimit.isBefore(end)) ? byLimit : end;
            }
            return end;
        }
        if (timeLimitSeconds != null) {
            return startedAt.plusSeconds(timeLimitSeconds);
        }
        return deadline;
    }

    private static boolean requiresExamLock(Quiz quiz) {
        if (quiz.getQuizType() == QuizType.MINI_QUIZ) {
            return false;
        }
        return quiz.getTimeLimitSeconds() != null
                || (quiz.getQuizType() == QuizType.MASS_EXAM && quiz.getEndTime() != null);
    }

    @Transactional(readOnly = true)
    public com.oep.assessment.dto.AttemptReviewResponse review(UUID attemptId, UUID studentId) {
        QuizAttempt attempt = attempts.findById(attemptId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Attempt not found"));
        if (!attempt.getEnrollment().getStudent().getId().equals(studentId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "This attempt does not belong to you");
        }
        boolean showScore = Boolean.TRUE.equals(attempt.getQuiz().getShowScore());
        List<QuizQuestion> pool = quizQuestions.findByQuiz_IdOrderByPositionAsc(attempt.getQuiz().getId());
        Map<UUID, BigDecimal> points = pool.stream().collect(Collectors.toMap(
                qq -> qq.getQuestion().getId(), QuizQuestion::getPoints));
        List<QuizAnswer> submittedAnswers = quizAnswers.findByAttempt_Id(attemptId);
        BigDecimal maxScore = submittedAnswers.stream()
                .map(a -> points.getOrDefault(a.getQuestion().getId(), BigDecimal.ZERO))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal score = quizResults.findByAttempt_Id(attemptId)
                .map(QuizResult::getFinalScore).orElse(BigDecimal.ZERO);
        Instant now = Instant.now();
        boolean postTestWindowOpen = isPostTestWindowOpen(attempt.getQuiz(), now);
        boolean showFeedback = canReleaseCorrectAnswers(attempt.getQuiz(), score, maxScore,
                attempt.getAttemptNumber(), now) && !postTestWindowOpen;
        var essays = submittedAnswers.stream()
                .filter(a -> a.getQuestion().getQuestionType() == QuestionType.ESSAY)
                .map(a -> new com.oep.assessment.dto.AttemptReviewResponse.EssayReview(a.getQuestion().getQuestionText(), a.getTextAnswer(),
                        pool.stream().filter(qq -> qq.getQuestion().getId().equals(a.getQuestion().getId())).map(QuizQuestion::getPoints).findFirst().orElse(BigDecimal.ONE),
                        showScore ? a.getAwardedScore() : null, showFeedback ? a.getFeedback() : null,
                        a.getAwardedScore() != null))
                .toList();
        var mistakes = showFeedback && attempt.getStatus() != QuizAttemptStatus.IN_PROGRESS
                ? submittedAnswers.stream()
                    .filter(a -> Boolean.FALSE.equals(a.getCorrect()))
                    .filter(a -> a.getQuestion().getQuestionType() == QuestionType.SINGLE_CHOICE
                            || a.getQuestion().getQuestionType() == QuestionType.MULTIPLE_CHOICE
                            || a.getQuestion().getQuestionType() == QuestionType.TRUE_FALSE)
                    .filter(a -> a.getSelectedOptionData() != null && !a.getSelectedOptionData().equals("[]"))
                    .filter(a -> a.getReviewSnapshotHash() != null)
                    .map(a -> new com.oep.assessment.dto.AttemptReviewResponse.MistakeReview(
                            a.getQuestion().getId(), a.getQuestion().getQuestionText()))
                    .toList()
                : List.<com.oep.assessment.dto.AttemptReviewResponse.MistakeReview>of();
        return new com.oep.assessment.dto.AttemptReviewResponse(
                attemptId, attempt.getAttemptNumber(), essays, mistakes);
    }

    private StudentQuizResponse toResponse(Quiz quiz, Enrollment enrollment) {
        List<QuizAttempt> myAttempts = attempts.findByQuiz_IdAndEnrollment_IdOrderByAttemptNumberAsc(quiz.getId(), enrollment.getId());
        int used = myAttempts.size();
        Instant now = Instant.now();
        boolean hasInProgress = myAttempts.stream()
                .anyMatch(a -> a.getStatus() == QuizAttemptStatus.IN_PROGRESS && !isExpired(a, quiz, now));
        boolean effectivelyArchived = enrollment.isEffectivelyArchived(now);
        boolean enrollmentEligible = (enrollment.getStatus() == EnrollmentStatus.ACTIVE && !effectivelyArchived)
                || (effectivelyArchived && quiz.getQuizType() == QuizType.MINI_QUIZ);
        boolean open = enrollmentEligible && !quiz.isLocked()
                && (quiz.getDeadline() == null || now.isBefore(quiz.getDeadline()));

        Instant lateEntryCutoff = (quiz.getQuizType() == QuizType.MASS_EXAM && quiz.getStartTime() != null)
                ? quiz.getStartTime().plusSeconds(MASS_EXAM_LATE_ENTRY_SECONDS)
                : null;
        boolean massWindowOpen = quiz.getQuizType() != QuizType.MASS_EXAM
                || ((quiz.getStartTime() == null || !now.isBefore(quiz.getStartTime()))
                && (quiz.getEndTime() == null || now.isBefore(quiz.getEndTime()))
                && (hasInProgress || lateEntryCutoff == null || !now.isAfter(lateEntryCutoff)));

        BigDecimal rawBest = computeBestScore(quiz, myAttempts);
        BigDecimal maxScore = quizQuestions.findByQuiz_IdOrderByPositionAsc(quiz.getId()).stream()
                .map(QuizQuestion::getPoints).reduce(BigDecimal.ZERO, BigDecimal::add);
        boolean passed = rawBest != null && maxScore.signum() > 0 && !isUnder70Percent(rawBest, maxScore);

        PostTestGate gate = evaluatePostTestGate(quiz, enrollment, myAttempts, maxScore, now);
        int effectiveMax = effectiveMaxAttempts(quiz);
        boolean canAttempt = open && massWindowOpen && (hasInProgress
                || (!gate.cooldownActive() && !gate.remediationRequired()
                && (quiz.getQuizType() == QuizType.MINI_QUIZ || used < effectiveMax)));

        BigDecimal best = Boolean.TRUE.equals(quiz.getShowScore()) ? rawBest : null;
        return new StudentQuizResponse(
                quiz.getId(),
                quiz.getCourse().getId(),
                quiz.getLesson() == null ? null : quiz.getLesson().getId(),
                quiz.getTitle(),
                quiz.getDescription(),
                quiz.getTimeLimitSeconds(),
                quiz.getDeadline(),
                quiz.getQuizType() == QuizType.MINI_QUIZ ? null : effectiveMax,
                quiz.getGradingPolicy(),
                quiz.isLocked(),
                used,
                canAttempt,
                hasInProgress,
                passed,
                best,
                quiz.getQuizType(),
                quiz.getWeightPercent(),
                quiz.getStartTime(),
                quiz.getEndTime(),
                lateEntryCutoff,
                gate.remediationRequired(),
                gate.remediationVideoPercent(),
                gate.cooldownUntil());
    }

    static int effectiveMaxAttempts(Quiz quiz) {
        return switch (quiz.getQuizType()) {
            case PRE_TEST, MASS_EXAM -> 1;
            case MINI_QUIZ -> Integer.MAX_VALUE;
            default -> quiz.getMaxAttempts();
        };
    }

    static boolean isPostTestWindowOpen(Quiz quiz, Instant now) {
        return quiz.getQuizType() == QuizType.POST_TEST
                && ((quiz.getEndTime() != null && now.isBefore(quiz.getEndTime()))
                || (quiz.getDeadline() != null && now.isBefore(quiz.getDeadline())));
    }

    static boolean canReleaseCorrectAnswers(Quiz quiz, BigDecimal score,
                                            BigDecimal maxScore, int attemptNumber, Instant now) {
        return com.oep.coremodel.quiz.QuizAnswerReleasePolicy.canRelease(
                quiz, score, maxScore, attemptNumber, now);
    }

    private BigDecimal computeBestScore(Quiz quiz, List<QuizAttempt> myAttempts) {
        List<BigDecimal> scores = myAttempts.stream()
                .map(a -> quizResults.findByAttempt_Id(a.getId()).map(QuizResult::getFinalScore).orElse(null))
                .filter(Objects::nonNull)
                .toList();
        if (scores.isEmpty()) {
            return null;
        }
        return switch (quiz.getGradingPolicy()) {
            case HIGHEST -> scores.stream().max(Comparator.naturalOrder()).orElse(null);
            case LATEST -> scores.get(scores.size() - 1);
            case AVERAGE -> scores.stream().reduce(BigDecimal.ZERO, BigDecimal::add)
                    .divide(BigDecimal.valueOf(scores.size()), 2, RoundingMode.HALF_UP);
        };
    }

    private Quiz findQuiz(UUID quizId) {
        return quizzes.findById(quizId).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Quiz not found"));
    }

    private Enrollment requireAttemptableEnrollment(Quiz quiz, UUID studentId) {
        Enrollment enrollment = enrollments.findByCourseIdAndStudentId(quiz.getCourse().getId(), studentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_ENROLLED, "Not enrolled in this course"));
        if (enrollment.getStatus() != EnrollmentStatus.ACTIVE && enrollment.getStatus() != EnrollmentStatus.ARCHIVED_STATIC) {
            throw new BusinessException(ErrorCode.NOT_ENROLLED, "Enrollment is not active");
        }
        if (enrollment.isEffectivelyArchived(Instant.now()) && quiz.getQuizType() != QuizType.MINI_QUIZ) {
            throw new BusinessException(ErrorCode.ACCESS_EXPIRED,
                    "Thời hạn truy cập khóa học đã kết thúc — chỉ có thể làm Mini Quiz ôn tập");
        }
        return enrollment;
    }

    private Enrollment requireReadableEnrollment(UUID courseId, UUID studentId) {
        Enrollment enrollment = enrollments.findByCourseIdAndStudentId(courseId, studentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_ENROLLED, "Not enrolled in this course"));
        if (enrollment.getStatus() != EnrollmentStatus.ACTIVE
                && enrollment.getStatus() != EnrollmentStatus.COMPLETED
                && enrollment.getStatus() != EnrollmentStatus.ARCHIVED_STATIC) {
            throw new BusinessException(ErrorCode.NOT_ENROLLED, "Enrollment is not active");
        }
        return enrollment;
    }

    private String toJson(List<UUID> ids) {
        try {
            return objectMapper.writeValueAsString(ids);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize selected options", e);
        }
    }
}
