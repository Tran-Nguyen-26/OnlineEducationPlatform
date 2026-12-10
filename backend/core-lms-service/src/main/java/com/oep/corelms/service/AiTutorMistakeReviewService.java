package com.oep.corelms.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.oep.corelms.repository.QuestionOptionRepository;
import com.oep.corelms.repository.QuizAnswerRepository;
import com.oep.corelms.repository.QuizAttemptRepository;
import com.oep.corelms.repository.QuizQuestionRepository;
import com.oep.corelms.repository.QuizResultRepository;
import com.oep.coremodel.entity.quiz.QuestionOption;
import com.oep.coremodel.entity.quiz.QuizAnswer;
import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.entity.quiz.QuizQuestion;
import com.oep.coremodel.enums.QuestionType;
import com.oep.coremodel.enums.QuizAttemptStatus;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import com.oep.coremodel.quiz.QuizAnswerReleasePolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Supplies only a verified, released wrong choice to the private AI service. */
@Service
@RequiredArgsConstructor
public class AiTutorMistakeReviewService {
    private final QuizAttemptRepository attempts;
    private final QuizAnswerRepository answers;
    private final QuizQuestionRepository quizQuestions;
    private final QuizResultRepository results;
    private final QuestionOptionRepository options;
    private final ObjectMapper mapper;

    @Transactional(readOnly = true)
    public Map<String, Object> releasedWrongChoice(UUID studentId, UUID courseId,
                                                    UUID attemptId, UUID questionId) {
        QuizAttempt attempt = attempts.findById(attemptId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Attempt not found"));
        if (!attempt.getEnrollment().getStudent().getId().equals(studentId)
                || !attempt.getQuiz().getCourse().getId().equals(courseId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Attempt is not available");
        }
        if (attempt.getStatus() == QuizAttemptStatus.IN_PROGRESS) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Quiz answers are not released");
        }
        List<QuizQuestion> pool = quizQuestions.findByQuiz_IdOrderByPositionAsc(attempt.getQuiz().getId());
        Map<UUID, BigDecimal> points = pool.stream().collect(Collectors.toMap(
                item -> item.getQuestion().getId(), QuizQuestion::getPoints));
        BigDecimal maxScore = answers.findByAttempt_Id(attemptId).stream()
                .map(item -> points.getOrDefault(item.getQuestion().getId(), BigDecimal.ZERO))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal score = results.findByAttempt_Id(attemptId)
                .map(item -> item.getFinalScore()).orElse(BigDecimal.ZERO);
        if (!QuizAnswerReleasePolicy.canRelease(attempt.getQuiz(), score, maxScore,
                attempt.getAttemptNumber(), Instant.now())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Quiz answers are not released");
        }
        QuizAnswer answer = answers.findByAttempt_IdAndQuestion_Id(attemptId, questionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Question is not in attempt"));
        QuestionType type = answer.getQuestion().getQuestionType();
        if (Boolean.TRUE.equals(answer.getCorrect()) ||
                (type != QuestionType.SINGLE_CHOICE && type != QuestionType.MULTIPLE_CHOICE
                        && type != QuestionType.TRUE_FALSE)) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED,
                    "Only a wrong choice question can be reviewed");
        }
        Set<UUID> selected = selectedIds(answer.getSelectedOptionData());
        if (selected.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "No option was selected");
        }
        List<QuestionOption> choices = options.findByQuestion_IdOrderByPositionAsc(questionId);
        if (answer.getReviewSnapshotHash() == null
                || !answer.getReviewSnapshotHash().equals(
                    com.oep.coremodel.quiz.QuizReviewFingerprint.of(answer.getQuestion(), choices))) {
            throw new BusinessException(ErrorCode.AI_TUTOR_UNAVAILABLE,
                    "Quiz question changed after submission");
        }
        List<String> chosenText = choices.stream().filter(item -> selected.contains(item.getId()))
                .map(QuestionOption::getOptionText).toList();
        List<String> correctText = choices.stream().filter(QuestionOption::isCorrect)
                .map(QuestionOption::getOptionText).toList();
        if (chosenText.size() != selected.size() || correctText.isEmpty()) {
            throw new BusinessException(ErrorCode.AI_TUTOR_UNAVAILABLE,
                    "Quiz options have changed; review is unavailable");
        }
        return Map.of(
                "attempt_id", attemptId.toString(),
                "question_id", questionId.toString(),
                "question", answer.getQuestion().getQuestionText(),
                "selected", chosenText,
                "correct", correctText,
                "question_version", answer.getReviewSnapshotHash(),
                "quiz_version", String.valueOf(attempt.getQuiz().getVersion()));
    }

    private Set<UUID> selectedIds(String raw) {
        if (raw == null || raw.isBlank()) return Set.of();
        try {
            JsonNode root = mapper.readTree(raw);
            if (!root.isArray()) return Set.of();
            java.util.HashSet<UUID> result = new java.util.HashSet<>();
            for (JsonNode item : root) result.add(UUID.fromString(item.asText()));
            return result;
        } catch (Exception ignored) {
            return Set.of();
        }
    }
}
