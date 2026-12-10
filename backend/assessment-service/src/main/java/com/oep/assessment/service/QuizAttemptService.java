package com.oep.assessment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.oep.assessment.dto.AttemptResultResponse;
import com.oep.assessment.dto.AttemptResultResponse.QuestionResult;
import com.oep.assessment.dto.AttemptSummaryResponse;
import com.oep.assessment.dto.StartAttemptResponse;
import com.oep.assessment.dto.StartAttemptResponse.OptionForAttempt;
import com.oep.assessment.dto.StartAttemptResponse.QuestionForAttempt;
import com.oep.assessment.dto.StudentQuizResponse;
import com.oep.assessment.dto.SubmitAttemptRequest;
import com.oep.assessment.dto.SubmitAttemptRequest.AnswerInput;
import com.oep.assessment.repository.EnrollmentRepository;
import com.oep.assessment.repository.QuestionOptionRepository;
import com.oep.assessment.repository.QuizAnswerRepository;
import com.oep.assessment.repository.QuizAttemptRepository;
import com.oep.assessment.repository.QuizQuestionRepository;
import com.oep.assessment.repository.QuizRepository;
import com.oep.assessment.repository.QuizResultRepository;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.quiz.Question;
import com.oep.coremodel.entity.quiz.QuestionOption;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.entity.quiz.QuizAnswer;
import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.entity.quiz.QuizQuestion;
import com.oep.coremodel.entity.quiz.QuizResult;
import com.oep.coremodel.enums.EnrollmentStatus;
import com.oep.coremodel.enums.QuestionType;
import com.oep.coremodel.enums.QuizAttemptStatus;
import com.oep.coremodel.enums.QuizType;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Starts/submits quiz attempts and auto-grades choice + keyword-fill questions. */
@Service
@RequiredArgsConstructor
public class QuizAttemptService {

    private final AuditTrail audit;
    private final QuizRepository quizzes;
    private final QuizQuestionRepository quizQuestions;
    private final QuestionOptionRepository questionOptions;
    private final QuizAttemptRepository attempts;
    private final QuizAnswerRepository quizAnswers;
    private final QuizResultRepository quizResults;
    private final EnrollmentRepository enrollments;
    private final ActiveExamLockPublisher activeExamLocks;
    private static final long LATE_GRACE_SECONDS = 30;

    private final ObjectMapper objectMapper;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private io.micrometer.core.instrument.MeterRegistry meters;

    @Transactional(readOnly = true)
    public List<StudentQuizResponse> listForCourse(UUID courseId, UUID studentId) {
        Enrollment enrollment = requireReadableEnrollment(courseId, studentId);
        return quizzes.findByCourse_IdOrderByCreatedAtDesc(courseId).stream().map(quiz -> toResponse(quiz, enrollment)).toList();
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

    @Transactional
    public StartAttemptResponse startAttempt(UUID quizId, UUID studentId) {
        Quiz quiz = findQuiz(quizId);
        Enrollment enrollment = enrollments.findByIdForUpdate(requireActiveEnrollment(quiz.getCourse().getId(), studentId).getId())
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_ENROLLED, "Not enrolled in this course"));
        if (quiz.isLocked()) {
            throw new BusinessException(ErrorCode.QUIZ_LOCKED, "Quiz is locked");
        }
        if (quiz.getDeadline() != null && Instant.now().isAfter(quiz.getDeadline())) {
            throw new BusinessException(ErrorCode.DEADLINE_PASSED, "Quiz deadline has passed");
        }
        CoursePhaseGuard.requireOpen(quiz.getCourse());

        List<QuizQuestion> pool = quizQuestions.findByQuiz_IdOrderByPositionAsc(quizId);
        if (pool.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Bài kiểm tra chưa có câu hỏi nào");
        }

        List<QuizAttempt> existing = attempts.findByQuiz_IdAndEnrollment_IdOrderByAttemptNumberAsc(quizId, enrollment.getId());
        Optional<QuizAttempt> inProgress = existing.stream().filter(a -> a.getStatus() == QuizAttemptStatus.IN_PROGRESS).findFirst();

        if (inProgress.isPresent()) {
            QuizAttempt current = inProgress.get();
            if (isExpired(current, quiz)) {
                autoTimeoutExpiredAttempt(current, quiz, pool);
            } else {
                activeExamLocks.started(current);
                return buildStartResponse(current, questionsFor(current, pool), quiz);
            }
        }
        if (existing.size() >= effectiveMaxAttempts(quiz)) {
            throw new BusinessException(ErrorCode.ATTEMPT_LIMIT_REACHED, "No attempts left for this quiz");
        }

        QuizAttempt attempt = new QuizAttempt();
        attempt.setQuiz(quiz);
        attempt.setEnrollment(enrollment);
        attempt.setAttemptNumber(existing.size() + 1);
        List<QuizQuestion> drawn = draw(quiz, pool);
        attempt.setSnapshotPayload(toSnapshotJson(drawn, pool, quiz));
        attempt = attempts.save(attempt);
        activeExamLocks.started(attempt);
        return buildStartResponse(attempt, drawn, quiz);
    }

    private boolean isExpired(QuizAttempt attempt, Quiz quiz) {
        return quiz.getTimeLimitSeconds() != null
                && Instant.now().isAfter(attempt.getStartedAt().plusSeconds(quiz.getTimeLimitSeconds() + LATE_GRACE_SECONDS));
    }

    private void autoTimeoutExpiredAttempt(QuizAttempt attempt, Quiz quiz, List<QuizQuestion> pool) {
        attempt.setStatus(QuizAttemptStatus.TIMED_OUT);
        attempt.setSubmittedAt(Instant.now());
        attempts.save(attempt);
        activeExamLocks.closed(attempt);
        QuizResult r = quizResults.findByAttempt_Id(attempt.getId()).orElseGet(() -> {
            QuizResult nr = new QuizResult();
            nr.setAttempt(attempt);
            return nr;
        });
        r.setAutoScore(BigDecimal.ZERO);
        r.setFinalScore(BigDecimal.ZERO);
        quizResults.save(r);
    }

    @Transactional
    public AttemptResultResponse submitAttempt(UUID attemptId, UUID studentId, SubmitAttemptRequest request) {
        QuizAttempt attempt = attempts.findByIdForUpdate(attemptId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Attempt not found"));
        if (!attempt.getEnrollment().getStudent().getId().equals(studentId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "This attempt does not belong to you");
        }
        if (attempt.getEnrollment().getStatus() != EnrollmentStatus.ACTIVE) {
            throw new BusinessException(ErrorCode.NOT_ENROLLED, "Enrollment is not active");
        }
        if (attempt.getStatus() != QuizAttemptStatus.IN_PROGRESS) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Attempt was already submitted");
        }

        Quiz quiz = attempt.getQuiz();
        if (quiz.isLocked()) {
            throw new BusinessException(ErrorCode.QUIZ_LOCKED, "Quiz is locked");
        }
        CoursePhaseGuard.requireOpen(quiz.getCourse());
        List<QuizQuestion> pool = quizQuestions.findByQuiz_IdOrderByPositionAsc(quiz.getId());
        List<QuizQuestion> questions = questionsFor(attempt, pool);
        List<UUID> questionIds = questions.stream().map(qq -> qq.getQuestion().getId()).toList();
        Map<UUID, List<QuestionOption>> optionsByQuestion = questionOptions.findByQuestion_IdIn(questionIds).stream()
                .collect(Collectors.groupingBy(o -> o.getQuestion().getId()));
        Map<UUID, AnswerInput> answerByQuestion = request.answers() == null ? Map.of()
                : request.answers().stream().collect(Collectors.toMap(AnswerInput::questionId, a -> a, (a, b) -> a));

        // Time limit is enforced server-side: the client auto-submits at 0, so anything beyond the grace window scores 0.
        boolean lateBeyondGrace = quiz.getTimeLimitSeconds() != null
                && Instant.now().isAfter(attempt.getStartedAt().plusSeconds(quiz.getTimeLimitSeconds() + LATE_GRACE_SECONDS));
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
                // Graded by hand later: no correctness / score yet.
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
                && Instant.now().isAfter(attempt.getStartedAt().plusSeconds(quiz.getTimeLimitSeconds()));
        attempt.setStatus(timedOut ? QuizAttemptStatus.TIMED_OUT : QuizAttemptStatus.SUBMITTED);
        attempt.setSubmittedAt(Instant.now());
        attempts.save(attempt);
        activeExamLocks.closed(attempt);

        QuizResult result = quizResults.findByAttempt_Id(attempt.getId()).orElseGet(() -> {
            QuizResult r = new QuizResult();
            r.setAttempt(attempt);
            return r;
        });
        BigDecimal total = recomputeScore(attempt, pool);
        result.setAutoScore(total);
        result.setFinalScore(total);
        quizResults.save(result);

        BigDecimal shownScore = Boolean.TRUE.equals(quiz.getShowScore()) ? total : null;
        BigDecimal maxScore = questions.stream().map(QuizQuestion::getPoints)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        List<QuestionResult> shownDetails = canReleaseCorrectAnswers(
                quiz, total, maxScore, attempt.getAttemptNumber(), Instant.now())
                ? questionResults : List.of();
        if (meters != null) {
            meters.counter("oep.quiz.submitted").increment();
        }
        audit.record(studentId, "QUIZ_SUBMIT", "QUIZ_ATTEMPT", attempt.getId(), java.util.Map.of("quizId", String.valueOf(attempt.getQuiz().getId())));
        return new AttemptResultResponse(attempt.getId(), attempt.getAttemptNumber(), attempt.getStatus(),
                attempt.getSubmittedAt(), shownScore, shownDetails, pendingManual);
    }

    private record SnapshotItem(UUID questionId, BigDecimal points, List<UUID> optionOrder) {}
    private record AttemptSnapshot(List<SnapshotItem> items, BigDecimal poolMax, boolean randomSubset) {}

    /** Questions of this attempt in the order they were drawn (immutable snapshot); legacy attempts fall back to pool. */
    List<QuizQuestion> questionsFor(QuizAttempt attempt, List<QuizQuestion> pool) {
        if (attempt.getSnapshotPayload() == null) {
            return pool;
        }
        Map<UUID, QuizQuestion> byId = pool.stream().collect(Collectors.toMap(qq -> qq.getQuestion().getId(), qq -> qq));
        AttemptSnapshot snap = parseSnapshot(attempt.getSnapshotPayload());
        if (snap != null) {
            return snap.items().stream().map(item -> {
                QuizQuestion existing = byId.get(item.questionId());
                if (existing != null) return existing;
                return null;
            }).filter(Objects::nonNull).toList();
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

    private StartAttemptResponse buildStartResponse(QuizAttempt attempt, List<QuizQuestion> questions, Quiz quiz) {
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

        long remaining = quiz.getTimeLimitSeconds() == null ? 0
                : Math.max(0, java.time.Duration.between(Instant.now(),
                attempt.getStartedAt().plusSeconds(quiz.getTimeLimitSeconds())).getSeconds());
        return new StartAttemptResponse(attempt.getId(), attempt.getAttemptNumber(), attempt.getStartedAt(),
                attempt.getQuiz().getTimeLimitSeconds(), remaining, questionDtos);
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
        boolean showFeedback = canReleaseCorrectAnswers(attempt.getQuiz(), score, maxScore,
                attempt.getAttemptNumber(), Instant.now());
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
        boolean hasInProgress = myAttempts.stream().anyMatch(a -> a.getStatus() == QuizAttemptStatus.IN_PROGRESS && !isExpired(a, quiz));
        boolean open = enrollment.getStatus() == EnrollmentStatus.ACTIVE && !quiz.isLocked()
                && (quiz.getDeadline() == null || Instant.now().isBefore(quiz.getDeadline()));
        boolean canAttempt = open && (hasInProgress || used < effectiveMaxAttempts(quiz));
        BigDecimal rawBest = computeBestScore(quiz, myAttempts);
        BigDecimal maxScore = quizQuestions.findByQuiz_IdOrderByPositionAsc(quiz.getId()).stream()
                .map(QuizQuestion::getPoints).reduce(BigDecimal.ZERO, BigDecimal::add);
        boolean passed = rawBest != null && maxScore.signum() > 0
                && rawBest.multiply(BigDecimal.valueOf(100)).divide(maxScore, 2, RoundingMode.HALF_UP)
                        .compareTo(BigDecimal.valueOf(70)) >= 0;
        BigDecimal best = Boolean.TRUE.equals(quiz.getShowScore()) ? rawBest : null;
        return new StudentQuizResponse(quiz.getId(), quiz.getQuizType(), quiz.getCourse().getId(),
                quiz.getLesson() == null ? null : quiz.getLesson().getId(), quiz.getTitle(), quiz.getDescription(),
                quiz.getTimeLimitSeconds(), quiz.getDeadline(),
                quiz.getQuizType() == QuizType.MINI_QUIZ ? null : effectiveMaxAttempts(quiz), quiz.getGradingPolicy(),
                quiz.isLocked(), used, canAttempt, hasInProgress, passed, best);
    }

    static int effectiveMaxAttempts(Quiz quiz) {
        return switch (quiz.getQuizType()) {
            case PRE_TEST, MASS_EXAM -> 1;
            case MINI_QUIZ -> Integer.MAX_VALUE;
            default -> quiz.getMaxAttempts();
        };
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

    private Enrollment requireActiveEnrollment(UUID courseId, UUID studentId) {
        Enrollment enrollment = enrollments.findByCourseIdAndStudentId(courseId, studentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_ENROLLED, "Not enrolled in this course"));
        if (enrollment.getStatus() != EnrollmentStatus.ACTIVE) {
            throw new BusinessException(ErrorCode.NOT_ENROLLED, "Enrollment is not active");
        }
        return enrollment;
    }

    private Enrollment requireReadableEnrollment(UUID courseId, UUID studentId) {
        Enrollment enrollment = enrollments.findByCourseIdAndStudentId(courseId, studentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_ENROLLED, "Not enrolled in this course"));
        if (enrollment.getStatus() != EnrollmentStatus.ACTIVE && enrollment.getStatus() != EnrollmentStatus.COMPLETED) {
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
