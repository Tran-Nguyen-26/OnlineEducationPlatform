package com.oep.worker.listener;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.oep.coremodel.constant.MessagingConstants;
import com.oep.coremodel.entity.quiz.Question;
import com.oep.coremodel.entity.quiz.QuestionOption;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.entity.quiz.QuizAnswer;
import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.entity.quiz.QuizQuestion;
import com.oep.coremodel.entity.quiz.QuizResult;
import com.oep.coremodel.enums.QuestionType;
import com.oep.coremodel.enums.QuizAttemptStatus;
import com.oep.coremodel.enums.QuizType;
import com.oep.coremodel.event.ExamSubmissionQueuedEvent;
import com.oep.worker.repository.QuestionOptionRepository;
import com.oep.worker.repository.QuizAnswerRepository;
import com.oep.worker.repository.QuizAttemptRepository;
import com.oep.worker.repository.QuizQuestionRepository;
import com.oep.worker.repository.QuizResultRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Consumes {@code QUEUE_EXAM_SUBMISSION} (W01): idempotently grades queued / auto-finalized Mass Exam attempts
 * from Redis {@code exam:draft:{attemptId}} (with DB QuizAnswer fallback) and cleans up draft & exam locks.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ExamSubmissionListener {

    public static final String DRAFT_KEY_PREFIX = "exam:draft:";
    public static final String ACTIVE_EXAM_KEY_PREFIX = "active_exam:";

    private final QuizAttemptRepository attempts;
    private final QuizAnswerRepository quizAnswers;
    private final QuizResultRepository quizResults;
    private final QuizQuestionRepository quizQuestions;
    private final QuestionOptionRepository questionOptions;
    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;
    private final TransactionTemplate tx;

    public record DraftAnswerEntry(
            UUID questionId,
            UUID selectedOptionId,
            List<UUID> selectedOptionIds,
            String textAnswer,
            String keywordAnswer,
            Instant interactionTimestamp,
            long clientSeq) {

        List<UUID> effectiveOptionIds() {
            if (selectedOptionIds != null && !selectedOptionIds.isEmpty()) {
                return selectedOptionIds.stream().filter(Objects::nonNull).toList();
            }
            return selectedOptionId == null ? List.of() : List.of(selectedOptionId);
        }

        String effectiveTextAnswer() {
            return textAnswer != null ? textAnswer : keywordAnswer;
        }
    }

    private record SnapshotItem(UUID questionId, BigDecimal points, List<UUID> optionOrder) {}
    private record AttemptSnapshot(List<SnapshotItem> items, BigDecimal poolMax, boolean randomSubset) {}
    private record ActiveExamLockView(@JsonAlias("attempt_id") UUID attemptId) {}

    @RabbitListener(queues = MessagingConstants.QUEUE_EXAM_SUBMISSION, containerFactory = "examSubmissionListenerFactory")
    public void onExamSubmission(ExamSubmissionQueuedEvent event) {
        processSubmission(event);
    }

    /** Idempotently grades and finalizes the attempt; safe for duplicate deliveries and auto-finalize sweeps. */
    public void processSubmission(ExamSubmissionQueuedEvent event) {
        if (event == null || event.attemptId() == null) {
            return;
        }
        Map<UUID, DraftAnswerEntry> draftMap = readDraftMap(event.attemptId());
        UUID[] studentIdHolder = new UUID[1];

        Boolean processed = tx.execute(status -> {
            QuizAttempt attempt = attempts.findByIdForUpdate(event.attemptId()).orElse(null);
            if (attempt == null) {
                log.warn("ExamSubmissionListener: attempt {} not found", event.attemptId());
                return false;
            }
            studentIdHolder[0] = attempt.getEnrollment().getStudent().getId();
            if (attempt.getStatus() == QuizAttemptStatus.GRADED
                    || attempt.getStatus() == QuizAttemptStatus.AUTO_FINALIZED) {
                log.debug("ExamSubmissionListener: attempt {} already {}, skipping", attempt.getId(), attempt.getStatus());
                return false;
            }

            List<QuizQuestion> pool = quizQuestions.findByQuiz_IdOrderByPositionAsc(attempt.getQuiz().getId());
            List<QuizQuestion> questions = questionsFor(attempt, pool);
            List<UUID> qIds = questions.stream().map(qq -> qq.getQuestion().getId()).toList();
            Map<UUID, List<QuestionOption>> optionsByQuestion = qIds.isEmpty() ? Map.of()
                    : questionOptions.findByQuestion_IdIn(qIds).stream()
                    .collect(Collectors.groupingBy(o -> o.getQuestion().getId()));
            Map<UUID, QuizAnswer> existingAnswers = quizAnswers.findByAttempt_Id(attempt.getId()).stream()
                    .collect(Collectors.toMap(a -> a.getQuestion().getId(), a -> a, (a, b) -> a));

            Instant effectiveEnd = computeEffectiveEnd(attempt.getQuiz(), attempt);
            for (QuizQuestion qq : questions) {
                Question question = qq.getQuestion();
                DraftAnswerEntry draft = draftMap.get(question.getId());
                QuizAnswer existing = existingAnswers.get(question.getId());

                Instant draftTs = draft != null ? draft.interactionTimestamp() : null;
                boolean draftAfterCutoff = attempt.getQuiz().getQuizType() == QuizType.MASS_EXAM
                        && effectiveEnd != null && draftTs != null && draftTs.isAfter(effectiveEnd);
                DraftAnswerEntry effectiveDraft = draftAfterCutoff ? null : draft;

                List<UUID> selected = resolveSelectedOptions(effectiveDraft, existing);
                String textAnswer = effectiveDraft != null ? effectiveDraft.effectiveTextAnswer()
                        : (existing != null ? existing.getTextAnswer() : null);
                Instant itemInteractionTs = effectiveDraft != null && effectiveDraft.interactionTimestamp() != null
                        ? effectiveDraft.interactionTimestamp()
                        : (existing != null && existing.getInteractionTimestamp() != null
                        ? existing.getInteractionTimestamp()
                        : event.interactionTimestamp());

                Boolean correct;
                BigDecimal awarded;
                String selectedJson = null;

                if (question.getQuestionType() == QuestionType.ESSAY) {
                    correct = null;
                    awarded = null;
                } else if (question.getQuestionType() == QuestionType.KEYWORD_FILL) {
                    String expected = question.getKeywordAnswer() == null ? "" : question.getKeywordAnswer().trim();
                    String actual = textAnswer == null ? "" : textAnswer.trim();
                    correct = !expected.isEmpty() && expected.equalsIgnoreCase(actual);
                    awarded = correct ? qq.getPoints() : BigDecimal.ZERO;
                } else {
                    List<QuestionOption> validOptions = optionsByQuestion.getOrDefault(question.getId(), List.of());
                    Set<UUID> validIds = validOptions.stream().map(QuestionOption::getId).collect(Collectors.toSet());
                    List<UUID> sanitized = selected.stream().filter(validIds::contains).toList();
                    if ((question.getQuestionType() == QuestionType.SINGLE_CHOICE
                            || question.getQuestionType() == QuestionType.TRUE_FALSE) && sanitized.size() > 1) {
                        sanitized = List.of(sanitized.get(0));
                    }
                    Set<UUID> correctIds = validOptions.stream()
                            .filter(QuestionOption::isCorrect)
                            .map(QuestionOption::getId)
                            .collect(Collectors.toSet());
                    correct = !sanitized.isEmpty() && new HashSet<>(sanitized).equals(correctIds);
                    selectedJson = toJson(sanitized);
                    awarded = correct ? qq.getPoints() : BigDecimal.ZERO;
                }

                QuizAnswer answerEntity = existing != null ? existing : new QuizAnswer();
                answerEntity.setAttempt(attempt);
                answerEntity.setQuestion(question);
                answerEntity.setSelectedOptionData(selectedJson);
                answerEntity.setTextAnswer(textAnswer);
                answerEntity.setCorrect(correct);
                answerEntity.setAwardedScore(awarded);
                answerEntity.setInteractionTimestamp(itemInteractionTs);
                quizAnswers.save(answerEntity);
            }
            quizAnswers.flush();

            BigDecimal total = recomputeScore(attempt, pool);
            QuizResult result = quizResults.findByAttempt_Id(attempt.getId()).orElseGet(() -> {
                QuizResult r = new QuizResult();
                r.setAttempt(attempt);
                return r;
            });
            result.setAutoScore(total);
            result.setFinalScore(total);
            quizResults.save(result);

            attempt.setStatus(event.autoFinalized() ? QuizAttemptStatus.AUTO_FINALIZED : QuizAttemptStatus.GRADED);
            if (attempt.getSubmittedAt() == null) {
                attempt.setSubmittedAt(event.submittedAt() != null ? event.submittedAt() : Instant.now());
            }
            if (attempt.getInteractionTimestamp() == null && event.interactionTimestamp() != null) {
                attempt.setInteractionTimestamp(event.interactionTimestamp());
            }
            attempts.save(attempt);
            return true;
        });

        if (Boolean.TRUE.equals(processed)) {
            deleteDraftCache(event.attemptId());
            if (studentIdHolder[0] != null) {
                clearActiveExamLockIfOwned(studentIdHolder[0], event.attemptId());
            }
        }
    }

    public void clearActiveExamLockIfOwned(UUID studentId, UUID attemptId) {
        try {
            String key = ACTIVE_EXAM_KEY_PREFIX + studentId;
            String raw = redis.opsForValue().get(key);
            if (raw == null || raw.isBlank()) {
                return;
            }
            ActiveExamLockView lock = mapper.readValue(raw, ActiveExamLockView.class);
            if (lock.attemptId() == null || lock.attemptId().equals(attemptId)) {
                redis.delete(key);
            }
        } catch (Exception e) {
            log.warn("Failed to clear active_exam lock for student {}: {}", studentId, e.getMessage());
        }
    }

    private static Instant computeEffectiveEnd(Quiz quiz, QuizAttempt attempt) {
        if (quiz == null || quiz.getQuizType() != QuizType.MASS_EXAM) {
            return null;
        }
        Instant end = quiz.getEndTime();
        if (quiz.getTimeLimitSeconds() != null && attempt.getStartedAt() != null) {
            Instant byLimit = attempt.getStartedAt().plusSeconds(quiz.getTimeLimitSeconds());
            end = (end == null || byLimit.isBefore(end)) ? byLimit : end;
        }
        return end;
    }

    private void deleteDraftCache(UUID attemptId) {
        try {
            redis.delete(DRAFT_KEY_PREFIX + attemptId);
        } catch (Exception e) {
            log.warn("Failed to delete draft cache for attempt {}: {}", attemptId, e.getMessage());
        }
    }

    private Map<UUID, DraftAnswerEntry> readDraftMap(UUID attemptId) {
        try {
            String raw = redis.opsForValue().get(DRAFT_KEY_PREFIX + attemptId);
            if (raw == null || raw.isBlank()) {
                return Map.of();
            }
            return mapper.readValue(raw, new TypeReference<Map<UUID, DraftAnswerEntry>>() {});
        } catch (Exception e) {
            log.warn("Failed to read draft cache for attempt {}, falling back to DB answers: {}", attemptId, e.getMessage());
            return Map.of();
        }
    }

    private List<UUID> resolveSelectedOptions(DraftAnswerEntry draft, QuizAnswer existing) {
        if (draft != null) {
            return draft.effectiveOptionIds();
        }
        if (existing != null && existing.getSelectedOptionData() != null && !existing.getSelectedOptionData().isBlank()) {
            try {
                return mapper.readValue(existing.getSelectedOptionData(),
                        mapper.getTypeFactory().constructCollectionType(List.class, UUID.class));
            } catch (Exception e) {
                return List.of();
            }
        }
        return List.of();
    }

    private List<QuizQuestion> questionsFor(QuizAttempt attempt, List<QuizQuestion> pool) {
        if (attempt.getSnapshotPayload() == null) {
            return pool;
        }
        Map<UUID, QuizQuestion> byId = pool.stream().collect(Collectors.toMap(qq -> qq.getQuestion().getId(), qq -> qq));
        AttemptSnapshot snap = parseSnapshot(attempt.getSnapshotPayload());
        if (snap != null) {
            return snap.items().stream().map(item -> byId.get(item.questionId())).filter(Objects::nonNull).toList();
        }
        try {
            List<UUID> ids = mapper.readValue(attempt.getSnapshotPayload(),
                    mapper.getTypeFactory().constructCollectionType(List.class, UUID.class));
            return ids.stream().map(byId::get).filter(Objects::nonNull).toList();
        } catch (Exception e) {
            return pool;
        }
    }

    private AttemptSnapshot parseSnapshot(String payload) {
        if (payload == null || !payload.trim().startsWith("{")) {
            return null;
        }
        try {
            return mapper.readValue(payload, AttemptSnapshot.class);
        } catch (Exception e) {
            return null;
        }
    }

    private BigDecimal recomputeScore(QuizAttempt attempt, List<QuizQuestion> pool) {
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

    private String toJson(List<UUID> ids) {
        try {
            return mapper.writeValueAsString(ids);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize selected options", e);
        }
    }
}
