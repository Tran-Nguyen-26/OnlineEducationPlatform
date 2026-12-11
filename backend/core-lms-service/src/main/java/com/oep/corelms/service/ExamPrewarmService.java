package com.oep.corelms.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.oep.corelms.repository.QuestionOptionRepository;
import com.oep.corelms.repository.QuizQuestionRepository;
import com.oep.corelms.repository.QuizRepository;
import com.oep.coremodel.entity.quiz.Question;
import com.oep.coremodel.entity.quiz.QuestionOption;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.entity.quiz.QuizQuestion;
import com.oep.coremodel.enums.QuestionType;
import com.oep.coremodel.enums.QuizType;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Pre-warms public quiz questions/options and grading key payloads into Redis (TTL 24h) for Mass Exam starts. */
@Service
@RequiredArgsConstructor
public class ExamPrewarmService {

    public static final String PUBLIC_KEY_PREFIX = "exam:prewarm:";
    public static final String GRADING_KEY_PREFIX = "exam:prewarm:key:";
    public static final Duration PREWARM_TTL = Duration.ofHours(24);

    private final QuizRepository quizzes;
    private final QuizQuestionRepository quizQuestions;
    private final QuestionOptionRepository questionOptions;
    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;

    public record PrewarmResponse(UUID quizId, int questionCount, Instant prewarmedAt, long ttlSeconds) {}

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

    public record PrewarmGradingKeyPayload(
            UUID quizId,
            List<PrewarmQuestionKey> questions) {
        public record PrewarmQuestionKey(
                UUID questionId,
                QuestionType questionType,
                BigDecimal points,
                String keywordAnswer,
                List<UUID> correctOptionIds) {}
    }

    @Transactional(readOnly = true)
    public PrewarmResponse prewarm(UUID quizId) {
        Quiz quiz = quizzes.findById(quizId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Quiz not found"));
        List<QuizQuestion> pool = quizQuestions.findByQuiz_IdOrderByPositionAsc(quizId);
        if (pool.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Bài kiểm tra chưa có câu hỏi nào");
        }

        List<PrewarmPublicPayload.PrewarmQuestion> publicQuestions = new ArrayList<>(pool.size());
        List<PrewarmGradingKeyPayload.PrewarmQuestionKey> keyQuestions = new ArrayList<>(pool.size());

        for (QuizQuestion qq : pool) {
            Question q = qq.getQuestion();
            List<QuestionOption> opts = questionOptions.findByQuestion_IdOrderByPositionAsc(q.getId());
            List<PrewarmPublicPayload.PrewarmOption> publicOpts = opts.stream()
                    .map(o -> new PrewarmPublicPayload.PrewarmOption(o.getId(), o.getOptionText(), o.getPosition()))
                    .toList();
            List<UUID> correctIds = opts.stream()
                    .filter(QuestionOption::isCorrect)
                    .map(QuestionOption::getId)
                    .toList();
            publicQuestions.add(new PrewarmPublicPayload.PrewarmQuestion(
                    q.getId(),
                    q.getQuestionType(),
                    q.getQuestionText(),
                    qq.getPosition(),
                    qq.getPoints(),
                    publicOpts));
            keyQuestions.add(new PrewarmGradingKeyPayload.PrewarmQuestionKey(
                    q.getId(),
                    q.getQuestionType(),
                    qq.getPoints(),
                    q.getKeywordAnswer(),
                    correctIds));
        }

        PrewarmPublicPayload publicPayload = new PrewarmPublicPayload(
                quiz.getId(),
                quiz.getCourse().getId(),
                quiz.getQuizType(),
                quiz.getTimeLimitSeconds(),
                quiz.getStartTime(),
                quiz.getEndTime(),
                Boolean.TRUE.equals(quiz.getRandomizeQuestions()),
                Boolean.TRUE.equals(quiz.getRandomizeAnswers()),
                quiz.getRandomQuestionCount(),
                publicQuestions);
        PrewarmGradingKeyPayload keyPayload = new PrewarmGradingKeyPayload(quiz.getId(), keyQuestions);

        try {
            redis.opsForValue().set(PUBLIC_KEY_PREFIX + quizId, mapper.writeValueAsString(publicPayload), PREWARM_TTL);
            redis.opsForValue().set(GRADING_KEY_PREFIX + quizId, mapper.writeValueAsString(keyPayload), PREWARM_TTL);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to write prewarm quiz cache to Redis", ex);
        }

        return new PrewarmResponse(quizId, publicQuestions.size(), Instant.now(), PREWARM_TTL.toSeconds());
    }
}
