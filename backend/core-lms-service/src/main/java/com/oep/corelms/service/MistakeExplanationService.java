package com.oep.corelms.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.oep.corelms.repository.AiMistakeExplanationRepository;
import com.oep.corelms.repository.CourseRepository;
import com.oep.corelms.repository.QuestionOptionRepository;
import com.oep.corelms.repository.QuestionRepository;
import com.oep.corelms.repository.QuizAttemptRepository;
import com.oep.corelms.repository.QuizQuestionRepository;
import com.oep.corelms.repository.QuizResultRepository;
import com.oep.corelms.security.AiTutorAssertionIssuer;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.quiz.AiMistakeExplanation;
import com.oep.coremodel.entity.quiz.Question;
import com.oep.coremodel.entity.quiz.QuestionOption;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.entity.quiz.QuizQuestion;
import com.oep.coremodel.entity.quiz.QuizResult;
import com.oep.coremodel.enums.CourseLifecycleStatus;
import com.oep.coremodel.enums.EnrollmentStatus;
import com.oep.coremodel.enums.MistakeExplanationSource;
import com.oep.coremodel.enums.QuizAttemptStatus;
import com.oep.coremodel.enums.QuizType;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Mistake explanation cache &amp; generation (INV-14, INV-08).
 * Cache hits serve in &lt;50ms even under {@code ARCHIVED_STATIC} or {@code system:exam-panic};
 * cache misses respect archived, panic, and active exam guards before calling Python {@code /internal/v1/ai/mistake-explain}.
 */
@Slf4j
@Service
public class MistakeExplanationService {

    public static final String DEFAULT_PROMPT_VERSION = "v1";
    private static final Duration CACHE_TTL = Duration.ofDays(7);

    public record ExplainMistakeRequest(
            @NotNull UUID questionId,
            @NotNull UUID selectedOptionId,
            UUID attemptId) {
    }

    public record MistakeExplainResponse(
            UUID questionId,
            UUID selectedOptionId,
            String promptVersion,
            String explanation,
            MistakeExplanationSource source,
            boolean cacheHit,
            long latencyMs,
            String model) {
    }

    public record MistakeCacheEntryDto(
            UUID id,
            UUID courseId,
            UUID questionId,
            String questionText,
            UUID selectedOptionId,
            String selectedOptionText,
            String promptVersion,
            String explanation,
            MistakeExplanationSource source,
            long hitCount,
            Integer inputTokens,
            Integer outputTokens,
            String model,
            Instant createdAt,
            Instant updatedAt) {

        static MistakeCacheEntryDto from(AiMistakeExplanation entity) {
            return new MistakeCacheEntryDto(
                    entity.getId(),
                    entity.getCourse().getId(),
                    entity.getQuestion().getId(),
                    entity.getQuestion().getQuestionText(),
                    entity.getSelectedOption().getId(),
                    entity.getSelectedOption().getOptionText(),
                    entity.getPromptVersion(),
                    entity.getExplanation(),
                    entity.getSource(),
                    entity.getHitCount(),
                    entity.getInputTokens(),
                    entity.getOutputTokens(),
                    entity.getModel(),
                    entity.getCreatedAt(),
                    entity.getUpdatedAt());
        }
    }

    public record AdminUpsertMistakeRequest(
            @NotNull UUID questionId,
            @NotNull UUID selectedOptionId,
            @Size(max = 32) String promptVersion,
            @NotBlank String explanation) {
    }

    public record AdminUpdateMistakeRequest(@NotBlank String explanation) {
    }

    private record CachedMistake(UUID id, String explanation, MistakeExplanationSource source, String model) {
    }

    private record ValidatedContext(
            UUID enrollmentId,
            boolean effectivelyArchived,
            String questionText,
            String selectedOptionText,
            String correctOptionText) {
    }

    private record GeneratedExplanation(
            String explanation,
            Integer inputTokens,
            Integer outputTokens,
            String model,
            String promptVersion) {
    }

    private final CourseRepository courses;
    private final QuestionRepository questions;
    private final QuestionOptionRepository options;
    private final QuizAttemptRepository quizAttempts;
    private final QuizQuestionRepository quizQuestions;
    private final QuizResultRepository quizResults;
    private final AiMistakeExplanationRepository mistakes;
    private final EnrollmentAccessService enrollmentAccess;
    private final ExamLockCheckService examLockCheck;
    private final ExamPanicService examPanicService;
    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;
    private final TransactionTemplate tx;

    @Autowired(required = false)
    private AiTutorAssertionIssuer aiAssertionIssuer;

    @Autowired(required = false)
    private RestClient.Builder restClientBuilder;

    @Autowired(required = false)
    private LessonAccessService lessonAccess;

    @Value("${oep.ai-tutor.enabled:false}")
    private boolean aiTutorEnabled;

    @Value("${oep.ai-tutor.base-url:}")
    private String aiTutorBaseUrl;

    @PersistenceContext
    private EntityManager em;

    @Autowired
    public MistakeExplanationService(
            CourseRepository courses,
            QuestionRepository questions,
            QuestionOptionRepository options,
            QuizAttemptRepository quizAttempts,
            QuizQuestionRepository quizQuestions,
            QuizResultRepository quizResults,
            AiMistakeExplanationRepository mistakes,
            EnrollmentAccessService enrollmentAccess,
            ExamLockCheckService examLockCheck,
            ExamPanicService examPanicService,
            @Autowired(required = false) StringRedisTemplate redis,
            ObjectMapper mapper,
            PlatformTransactionManager txManager) {
        this.courses = courses;
        this.questions = questions;
        this.options = options;
        this.quizAttempts = quizAttempts;
        this.quizQuestions = quizQuestions;
        this.quizResults = quizResults;
        this.mistakes = mistakes;
        this.enrollmentAccess = enrollmentAccess;
        this.examLockCheck = examLockCheck;
        this.examPanicService = examPanicService;
        this.redis = redis;
        this.mapper = mapper;
        this.tx = new TransactionTemplate(txManager);
    }

    public MistakeExplainResponse explain(UUID userId, String role, UUID courseId, ExplainMistakeRequest request) {
        long startNanos = System.nanoTime();
        ValidatedContext ctx = tx.execute(status -> validateStudentContext(userId, role, courseId, request));
        checkNoBlockingExam(userId, courseId, ctx.enrollmentId());

        String key = cacheKey(request.questionId(), request.selectedOptionId(), DEFAULT_PROMPT_VERSION);
        CachedMistake redisHit = readRedisCache(key);
        if (redisHit != null) {
            incrementHitCountSafely(redisHit.id(), request.questionId(), request.selectedOptionId(), DEFAULT_PROMPT_VERSION);
            return new MistakeExplainResponse(
                    request.questionId(),
                    request.selectedOptionId(),
                    DEFAULT_PROMPT_VERSION,
                    redisHit.explanation(),
                    redisHit.source(),
                    true,
                    elapsedMs(startNanos),
                    redisHit.model());
        }

        Optional<AiMistakeExplanation> dbHit = tx.execute(status ->
                mistakes.findByQuestion_IdAndSelectedOption_IdAndPromptVersion(
                        request.questionId(), request.selectedOptionId(), DEFAULT_PROMPT_VERSION));
        if (dbHit != null && dbHit.isPresent()) {
            AiMistakeExplanation entry = dbHit.get();
            writeRedisCache(key, new CachedMistake(entry.getId(), entry.getExplanation(), entry.getSource(), entry.getModel()));
            incrementHitCountSafely(entry.getId(), request.questionId(), request.selectedOptionId(), DEFAULT_PROMPT_VERSION);
            return new MistakeExplainResponse(
                    request.questionId(),
                    request.selectedOptionId(),
                    entry.getPromptVersion(),
                    entry.getExplanation(),
                    entry.getSource(),
                    true,
                    elapsedMs(startNanos),
                    entry.getModel());
        }

        // Cache MISS guards
        if (ctx.effectivelyArchived()) {
            throw new BusinessException(ErrorCode.ARCHIVED_LLM_DISABLED,
                    "Tài khoản lưu trữ tĩnh chỉ có thể xem giải thích đã lưu sẵn, không thể gọi AI tạo giải thích mới");
        }
        if (examPanicService.getState().enabled()) {
            throw new BusinessException(ErrorCode.EXAM_PANIC_MODE,
                    "Hệ thống đang ưu tiên băng thông cho kỳ thi tập trung, tạm ngưng gọi AI tạo giải thích mới");
        }

        GeneratedExplanation generated = generateExplanation(userId, courseId, ctx);
        AiMistakeExplanation saved = persistGenerated(courseId, request.questionId(), request.selectedOptionId(), generated);
        writeRedisCache(
                cacheKey(request.questionId(), request.selectedOptionId(), saved.getPromptVersion()),
                new CachedMistake(saved.getId(), saved.getExplanation(), saved.getSource(), saved.getModel()));

        return new MistakeExplainResponse(
                request.questionId(),
                request.selectedOptionId(),
                saved.getPromptVersion(),
                saved.getExplanation(),
                saved.getSource(),
                false,
                elapsedMs(startNanos),
                saved.getModel());
    }

    @Transactional(readOnly = true)
    public List<MistakeCacheEntryDto> listForCourse(UUID courseId) {
        if (!courses.existsById(courseId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "Course not found");
        }
        return mistakes.findByCourse_IdOrderByUpdatedAtDesc(courseId).stream()
                .map(MistakeCacheEntryDto::from)
                .toList();
    }

    @Transactional
    public MistakeCacheEntryDto adminUpsert(UUID courseId, AdminUpsertMistakeRequest request) {
        Course course = courses.findById(courseId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Course not found"));
        Question question = validateQuestionInCourse(courseId, request.questionId());
        QuestionOption option = validateOptionOfQuestion(request.questionId(), request.selectedOptionId());
        String promptVersion = (request.promptVersion() == null || request.promptVersion().isBlank())
                ? DEFAULT_PROMPT_VERSION
                : request.promptVersion().trim();

        AiMistakeExplanation entity = mistakes
                .findByQuestion_IdAndSelectedOption_IdAndPromptVersion(
                        request.questionId(), request.selectedOptionId(), promptVersion)
                .orElseGet(() -> {
                    AiMistakeExplanation created = new AiMistakeExplanation();
                    created.setCourse(course);
                    created.setQuestion(question);
                    created.setSelectedOption(option);
                    created.setPromptVersion(promptVersion);
                    created.setHitCount(0L);
                    created.setModel("admin-curated");
                    return created;
                });
        entity.setExplanation(request.explanation().trim());
        entity.setSource(MistakeExplanationSource.ADMIN_EDITED);
        if (entity.getModel() == null || entity.getModel().isBlank()) {
            entity.setModel("admin-curated");
        }
        AiMistakeExplanation saved = mistakes.saveAndFlush(entity);
        writeRedisCache(
                cacheKey(saved.getQuestion().getId(), saved.getSelectedOption().getId(), saved.getPromptVersion()),
                new CachedMistake(saved.getId(), saved.getExplanation(), saved.getSource(), saved.getModel()));
        return MistakeCacheEntryDto.from(saved);
    }

    @Transactional
    public MistakeCacheEntryDto adminUpdate(UUID courseId, UUID id, AdminUpdateMistakeRequest request) {
        AiMistakeExplanation entity = mistakes.findById(id)
                .filter(e -> e.getCourse().getId().equals(courseId))
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Mistake explanation not found"));
        entity.setExplanation(request.explanation().trim());
        entity.setSource(MistakeExplanationSource.ADMIN_EDITED);
        AiMistakeExplanation saved = mistakes.saveAndFlush(entity);
        writeRedisCache(
                cacheKey(saved.getQuestion().getId(), saved.getSelectedOption().getId(), saved.getPromptVersion()),
                new CachedMistake(saved.getId(), saved.getExplanation(), saved.getSource(), saved.getModel()));
        return MistakeCacheEntryDto.from(saved);
    }

    @Transactional
    public void adminDelete(UUID courseId, UUID id) {
        AiMistakeExplanation entity = mistakes.findById(id)
                .filter(e -> e.getCourse().getId().equals(courseId))
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Mistake explanation not found"));
        String key = cacheKey(entity.getQuestion().getId(), entity.getSelectedOption().getId(), entity.getPromptVersion());
        mistakes.delete(entity);
        mistakes.flush();
        evictRedisCache(key);
    }

    private ValidatedContext validateStudentContext(UUID userId, String role, UUID courseId, ExplainMistakeRequest request) {
        if (!"STUDENT".equals(role)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Mistake explanation is available to students only");
        }
        Course course = courses.findById(courseId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Course not found"));
        Enrollment enrollment = enrollmentAccess.requireReadableEnrollment(courseId, userId);
        if (course.getLifecycleStatus() == CourseLifecycleStatus.DRAFT
                || course.getLifecycleStatus() == CourseLifecycleStatus.DISABLED
                || (course.getLifecycleStatus() == CourseLifecycleStatus.ARCHIVED
                    && enrollment.getStatus() == EnrollmentStatus.ACTIVE)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Course is not accessible");
        }

        Question question = validateQuestionInCourse(courseId, request.questionId());
        QuestionOption selectedOption = validateOptionOfQuestion(request.questionId(), request.selectedOptionId());

        if (request.attemptId() != null) {
            enforceAttemptVisibility(courseId, enrollment, request.attemptId());
        } else if (!enrollment.isEffectivelyArchived(Instant.now())) {
            enforceVisibilityWithoutAttemptId(courseId, enrollment, request.questionId());
        }

        String correctOptionText = options.findByQuestion_IdOrderByPositionAsc(request.questionId()).stream()
                .filter(QuestionOption::isCorrect)
                .map(QuestionOption::getOptionText)
                .collect(Collectors.joining("; "));

        return new ValidatedContext(
                enrollment.getId(),
                enrollment.isEffectivelyArchived(Instant.now()),
                question.getQuestionText(),
                selectedOption.getOptionText(),
                correctOptionText.isBlank() ? null : correctOptionText);
    }

    private void enforceVisibilityWithoutAttemptId(UUID courseId, Enrollment enrollment, UUID questionId) {
        if (em == null) {
            return;
        }
        var attemptsQuery = em.createQuery(
                "select a from QuizAttempt a where a.enrollment.id = :eid and a.quiz.course.id = :cid "
                        + "and a.quiz.id in (select qq.quiz.id from QuizQuestion qq where qq.question.id = :qid) "
                        + "order by a.submittedAt desc nulls first, a.startedAt desc",
                QuizAttempt.class);
        if (attemptsQuery != null) {
            List<QuizAttempt> found = attemptsQuery
                    .setParameter("eid", enrollment.getId())
                    .setParameter("cid", courseId)
                    .setParameter("qid", questionId)
                    .setMaxResults(1)
                    .getResultList();
            if (!found.isEmpty()) {
                enforceAttemptVisibility(courseId, enrollment, found.get(0));
                return;
            }
        }
        var restrictedQuizQuery = em.createQuery(
                "select count(qq) from QuizQuestion qq where qq.question.id = :qid "
                        + "and qq.quiz.course.id = :cid and qq.quiz.quizType in (:post, :mass)",
                Long.class);
        if (restrictedQuizQuery != null) {
            Long restricted = restrictedQuizQuery
                    .setParameter("qid", questionId)
                    .setParameter("cid", courseId)
                    .setParameter("post", QuizType.POST_TEST)
                    .setParameter("mass", QuizType.MASS_EXAM)
                    .getSingleResult();
            if (restricted != null && restricted > 0) {
                throw new BusinessException(ErrorCode.FORBIDDEN,
                        "Giải thích lỗi sai chỉ hiển thị sau khi bạn hoàn thành bài kiểm tra");
            }
        }
    }

    private void enforceAttemptVisibility(UUID courseId, Enrollment enrollment, UUID attemptId) {
        QuizAttempt attempt = quizAttempts.findById(attemptId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Quiz attempt not found"));
        enforceAttemptVisibility(courseId, enrollment, attempt);
    }

    private void enforceAttemptVisibility(UUID courseId, Enrollment enrollment, QuizAttempt attempt) {
        if (!attempt.getEnrollment().getId().equals(enrollment.getId())
                || !attempt.getQuiz().getCourse().getId().equals(courseId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Attempt does not belong to this student or course");
        }
        Quiz quiz = attempt.getQuiz();
        if (quiz.getQuizType() == QuizType.PRE_TEST) {
            return;
        }
        if (attempt.getStatus() == QuizAttemptStatus.IN_PROGRESS || attempt.getStatus() == QuizAttemptStatus.QUEUED) {
            throw new BusinessException(ErrorCode.FORBIDDEN,
                    "Giải thích lỗi sai chỉ hiển thị sau khi bài kiểm tra đã hoàn tất");
        }
        if (quiz.getQuizType() == QuizType.MASS_EXAM) {
            Instant releaseAt = quiz.getEndTime() != null ? quiz.getEndTime() : quiz.getDeadline();
            if (releaseAt == null || Instant.now().isBefore(releaseAt)) {
                throw new BusinessException(ErrorCode.FORBIDDEN,
                        "Giải thích lỗi sai của kỳ thi tập trung chỉ hiển thị sau khi ca thi kết thúc");
            }
            return;
        }
        BigDecimal maxScore = resolveMaxScore(attempt, quiz);
        BigDecimal finalScore = quizResults.findByAttempt_Id(attempt.getId())
                .map(QuizResult::getFinalScore)
                .orElse(BigDecimal.ZERO);
        boolean passed = maxScore.signum() > 0
                && finalScore.multiply(BigDecimal.valueOf(100))
                        .divide(maxScore, 2, RoundingMode.HALF_UP)
                        .compareTo(BigDecimal.valueOf(70)) >= 0;
        if (quiz.getQuizType() == QuizType.MINI_QUIZ) {
            if (!passed) {
                throw new BusinessException(ErrorCode.FORBIDDEN,
                        "Hãy đạt >= 70% Mini-quiz hoặc xem gợi ý Socratic trước khi mở giải thích chi tiết");
            }
            return;
        }
        if (quiz.getQuizType() == QuizType.POST_TEST) {
            int attemptsUsed = quizAttempts
                    .findByQuiz_IdAndEnrollment_IdOrderByAttemptNumberAsc(quiz.getId(), enrollment.getId())
                    .size();
            boolean attemptsLeft = attemptsUsed < quiz.getMaxAttempts();
            if (!passed && attemptsLeft) {
                throw new BusinessException(ErrorCode.FORBIDDEN,
                        "Giải thích lỗi sai của bài kiểm tra sau khóa chỉ hiển thị khi đạt >= 70% hoặc đã hết lượt thi");
            }
        }
    }

    private BigDecimal resolveMaxScore(QuizAttempt attempt, Quiz quiz) {
        String payload = attempt.getSnapshotPayload();
        if (payload != null && !payload.isBlank()) {
            try {
                JsonNode node = mapper.readTree(payload);
                JsonNode poolMax = node.get("poolMax");
                if (poolMax != null && poolMax.isNumber() && poolMax.decimalValue().signum() > 0) {
                    return poolMax.decimalValue();
                }
            } catch (Exception ignored) {
                // fall back to quiz questions sum
            }
        }
        return quizQuestions.findByQuiz_IdOrderByPositionAsc(quiz.getId()).stream()
                .map(QuizQuestion::getPoints)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private Question validateQuestionInCourse(UUID courseId, UUID questionId) {
        Question question = questions.findById(questionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Question not found"));
        boolean inBank = question.getQuestionBank() != null
                && question.getQuestionBank().getCourse() != null
                && courseId.equals(question.getQuestionBank().getCourse().getId());
        if (!inBank) {
            Long linked = em == null ? 0L : em.createQuery(
                            "select count(qq) from QuizQuestion qq where qq.question.id = :qid and qq.quiz.course.id = :cid",
                            Long.class)
                    .setParameter("qid", questionId)
                    .setParameter("cid", courseId)
                    .getSingleResult();
            if (linked == null || linked == 0L) {
                throw new BusinessException(ErrorCode.NOT_FOUND, "Question does not belong to this course");
            }
        }
        return question;
    }

    private QuestionOption validateOptionOfQuestion(UUID questionId, UUID selectedOptionId) {
        QuestionOption option = options.findById(selectedOptionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Question option not found"));
        if (!option.getQuestion().getId().equals(questionId)) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Option does not belong to this question");
        }
        return option;
    }

    private void checkNoBlockingExam(UUID userId, UUID courseId, UUID enrollmentId) {
        if (examLockCheck != null) {
            var activeExam = examLockCheck.inspectActiveExamFailClosed(userId);
            if (activeExam.isPresent() && !"MINI_QUIZ".equals(activeExam.get().quizType())) {
                throw new BusinessException(ErrorCode.QUIZ_LOCKED,
                        "Không thể gọi AI trong khi bạn đang làm bài kiểm tra");
            }
        }
        tx.executeWithoutResult(status -> {
            if (quizAttempts.existsByEnrollment_IdAndQuiz_Course_IdAndStatus(
                    enrollmentId, courseId, QuizAttemptStatus.IN_PROGRESS)) {
                Long blockingCount = em == null ? 1L : em.createQuery(
                                "select count(a) from QuizAttempt a where a.enrollment.id = :eid "
                                        + "and a.quiz.course.id = :cid and a.status = :st "
                                        + "and a.quiz.quizType <> :mini", Long.class)
                        .setParameter("eid", enrollmentId)
                        .setParameter("cid", courseId)
                        .setParameter("st", QuizAttemptStatus.IN_PROGRESS)
                        .setParameter("mini", QuizType.MINI_QUIZ)
                        .getSingleResult();
                if (blockingCount != null && blockingCount > 0) {
                    throw new BusinessException(ErrorCode.QUIZ_LOCKED,
                            "Không thể gọi AI trong khi bạn đang làm bài kiểm tra");
                }
            }
        });
    }

    private GeneratedExplanation generateExplanation(UUID userId, UUID courseId, ValidatedContext ctx) {
        if (!aiTutorEnabled || aiAssertionIssuer == null || aiTutorBaseUrl == null || aiTutorBaseUrl.isBlank()) {
            return buildDeterministicFallback(ctx);
        }
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(2_000);
        factory.setReadTimeout(25_000);
        var builder = restClientBuilder != null ? restClientBuilder : RestClient.builder();
        var client = builder.baseUrl(aiTutorBaseUrl.replaceAll("/+$", "")).requestFactory(factory).build();

        UUID requestId = UUID.randomUUID();
        List<UUID> readableLessonIds = lessonAccess == null ? null : tx.execute(status -> {
            Enrollment enrollment = enrollmentAccess.requireReadableEnrollment(courseId, userId);
            return List.copyOf(lessonAccess.readableLessonIds(enrollment));
        });
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("course_id", courseId);
        body.put("question_text", ctx.questionText());
        body.put("selected_option_text", ctx.selectedOptionText());
        if (ctx.correctOptionText() != null) {
            body.put("correct_option_text", ctx.correctOptionText());
        }
        if (readableLessonIds != null) {
            body.put("readable_lesson_ids", readableLessonIds);
        }
        body.put("prompt_version", DEFAULT_PROMPT_VERSION);

        String assertion = readableLessonIds != null
                ? aiAssertionIssuer.issueStudentWithLessonScope(userId, courseId, requestId, readableLessonIds)
                : aiAssertionIssuer.issueStudent(userId, courseId, requestId);

        try {
            String raw = client.post()
                    .uri("/internal/v1/ai/mistake-explain")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + assertion)
                    .header("X-Request-Id", requestId.toString())
                    .body(body)
                    .retrieve()
                    .body(String.class);
            JsonNode json = mapper.readTree(raw);
            String explanation = json.path("explanation").asText("");
            if (explanation.isBlank()) {
                throw new BusinessException(ErrorCode.AI_TUTOR_UNAVAILABLE, "AI Tutor returned an empty mistake explanation");
            }
            Integer inTok = json.hasNonNull("input_tokens") ? json.get("input_tokens").asInt() : null;
            Integer outTok = json.hasNonNull("output_tokens") ? json.get("output_tokens").asInt() : null;
            String model = json.hasNonNull("model") ? json.get("model").asText() : null;
            String pv = json.hasNonNull("prompt_version") ? json.get("prompt_version").asText(DEFAULT_PROMPT_VERSION) : DEFAULT_PROMPT_VERSION;
            return new GeneratedExplanation(explanation, inTok, outTok, model, pv);
        } catch (BusinessException ex) {
            throw ex;
        } catch (RestClientException | java.io.IOException ex) {
            throw new BusinessException(ErrorCode.AI_TUTOR_UNAVAILABLE, "AI Tutor is unavailable");
        }
    }

    private static GeneratedExplanation buildDeterministicFallback(ValidatedContext ctx) {
        StringBuilder sb = new StringBuilder();
        sb.append("Lựa chọn \"").append(ctx.selectedOptionText())
                .append("\" chưa phù hợp với câu hỏi \"").append(ctx.questionText()).append("\". ");
        sb.append("Bạn hãy xem lại tài liệu bài học liên quan để kiểm tra khái niệm cốt lõi và thử loại trừ lại các phương án.");
        return new GeneratedExplanation(sb.toString(), 0, 0, "deterministic-fallback", DEFAULT_PROMPT_VERSION);
    }

    private AiMistakeExplanation persistGenerated(UUID courseId, UUID questionId, UUID optionId, GeneratedExplanation generated) {
        try {
            return tx.execute(status -> {
                AiMistakeExplanation entity = new AiMistakeExplanation();
                entity.setCourse(courses.getReferenceById(courseId));
                entity.setQuestion(questions.getReferenceById(questionId));
                entity.setSelectedOption(options.getReferenceById(optionId));
                entity.setPromptVersion(generated.promptVersion());
                entity.setExplanation(generated.explanation());
                entity.setSource(MistakeExplanationSource.AI_GENERATED);
                entity.setHitCount(0L);
                entity.setInputTokens(generated.inputTokens());
                entity.setOutputTokens(generated.outputTokens());
                entity.setModel(generated.model());
                return mistakes.saveAndFlush(entity);
            });
        } catch (DataIntegrityViolationException concurrentInsert) {
            return tx.execute(status -> mistakes
                    .findByQuestion_IdAndSelectedOption_IdAndPromptVersion(questionId, optionId, generated.promptVersion())
                    .orElseThrow(() -> concurrentInsert));
        }
    }

    private void incrementHitCountSafely(UUID id, UUID questionId, UUID optionId, String promptVersion) {
        try {
            tx.executeWithoutResult(status -> {
                if (id != null) {
                    mistakes.incrementHitCount(id);
                } else {
                    mistakes.incrementHitCountByKey(questionId, optionId, promptVersion);
                }
            });
        } catch (Exception ex) {
            log.debug("Failed to increment mistake hit_count: {}", ex.getMessage());
        }
    }

    private CachedMistake readRedisCache(String key) {
        if (redis == null) {
            return null;
        }
        try {
            String raw = redis.opsForValue().get(key);
            if (raw == null || raw.isBlank()) {
                return null;
            }
            return mapper.readValue(raw, CachedMistake.class);
        } catch (Exception ex) {
            log.debug("Redis mistake cache read missed/failed for {}: {}", key, ex.getMessage());
            return null;
        }
    }

    private void writeRedisCache(String key, CachedMistake payload) {
        if (redis == null) {
            return;
        }
        try {
            redis.opsForValue().set(key, mapper.writeValueAsString(payload), CACHE_TTL);
        } catch (Exception ex) {
            log.debug("Redis mistake cache write failed for {}: {}", key, ex.getMessage());
        }
    }

    private void evictRedisCache(String key) {
        if (redis == null) {
            return;
        }
        try {
            redis.delete(key);
        } catch (DataAccessException ex) {
            log.debug("Redis mistake cache eviction failed for {}: {}", key, ex.getMessage());
        }
    }

    public static String cacheKey(UUID questionId, UUID selectedOptionId, String promptVersion) {
        return "ai:mistake:" + questionId + ":" + selectedOptionId + ":" + promptVersion;
    }

    private static long elapsedMs(long startNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
    }
}
