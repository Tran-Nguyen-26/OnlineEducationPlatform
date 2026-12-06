package com.oep.corelms.service;

import com.oep.corelms.dto.admin.CreateQuizRequest;
import com.oep.corelms.dto.admin.QuizResponse;
import com.oep.corelms.dto.admin.UpdateQuizRequest;
import com.oep.corelms.repository.CourseModuleRepository;
import com.oep.corelms.repository.CourseRepository;
import com.oep.corelms.repository.LessonRepository;
import com.oep.corelms.repository.QuizQuestionRepository;
import com.oep.corelms.repository.QuizRepository;
import com.oep.corelms.repository.UserRepository;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.course.CourseModule;
import com.oep.coremodel.entity.course.Lesson;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.enums.QuizGradingPolicy;
import com.oep.coremodel.enums.QuizType;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AdminQuizService {

    private final CourseRepository courses;
    private final CourseModuleRepository modules;
    private final LessonRepository lessons;
    private final QuizRepository quizzes;
    private final QuizQuestionRepository quizQuestions;
    private final UserRepository users;

    @Transactional
    public QuizResponse create(UUID courseId, UUID adminId, CreateQuizRequest request) {
        Course course = courses.findById(courseId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Course not found"));

        Quiz quiz = new Quiz();
        quiz.setCourse(course);
        quiz.setQuizType(request.quizType() == null ? QuizType.LEGACY : request.quizType());
        quiz.setLesson(resolveLesson(courseId, request.lessonId()));
        quiz.setModule(resolveModule(courseId, request.moduleId()));
        quiz.setCreatedBy(users.getReferenceById(adminId));
        applyFields(quiz, request.title(), request.description(), request.timeLimitSeconds(), request.deadline(),
                request.maxAttempts(), request.gradingPolicy(), request.randomizeQuestions(), request.randomizeAnswers(),
                request.showScore(), request.showCorrectAnswers(), request.randomQuestionCount(),
                request.quizType() != null ? request.quizType() : QuizType.POST_TEST,
                request.weightPercent(), request.startTime(), request.endTime());
        enforceAttemptPolicy(quiz, request.maxAttempts());

        return QuizResponse.from(quizzes.saveAndFlush(quiz), 0);
    }

    @Transactional(readOnly = true)
    public List<QuizResponse> list(UUID courseId) {
        return quizzes.findByCourse_IdOrderByCreatedAtDesc(courseId).stream()
                .map(quiz -> QuizResponse.from(quiz, quizQuestions.findByQuiz_IdOrderByPositionAsc(quiz.getId()).size()))
                .toList();
    }

    @Transactional
    public QuizResponse update(UUID quizId, UpdateQuizRequest request) {
        Quiz quiz = findOrThrow(quizId);
        if (quiz.isLocked()) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Quiz is locked");
        }
        if (request.quizType() != null && request.quizType() != quiz.getQuizType()) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION,
                    "Quiz type cannot be changed after creation");
        }
        if (request.version() != null && !request.version().equals(quiz.getVersion())) {
            throw new BusinessException(ErrorCode.STALE_VERSION, "Quiz đã được người khác cập nhật. Hãy tải lại trang rồi sửa lại.");
        }
        UUID courseId = quiz.getCourse().getId();
        quiz.setLesson(resolveLesson(courseId, request.lessonId()));
        quiz.setModule(resolveModule(courseId, request.moduleId()));
        applyFields(quiz, request.title(), request.description(), request.timeLimitSeconds(), request.deadline(),
                request.maxAttempts(), request.gradingPolicy(), request.randomizeQuestions(), request.randomizeAnswers(),
                request.showScore(), request.showCorrectAnswers(), request.randomQuestionCount(),
                request.quizType() != null ? request.quizType() : quiz.getQuizType(),
                request.weightPercent(), request.startTime(), request.endTime());
        enforceAttemptPolicy(quiz, request.maxAttempts());

        int questionCount = quizQuestions.findByQuiz_IdOrderByPositionAsc(quizId).size();
        return QuizResponse.from(quizzes.saveAndFlush(quiz), questionCount);
    }

    @Transactional
    public QuizResponse setLocked(UUID quizId, boolean locked) {
        Quiz quiz = findOrThrow(quizId);
        quiz.setLocked(locked);
        int questionCount = quizQuestions.findByQuiz_IdOrderByPositionAsc(quizId).size();
        return QuizResponse.from(quizzes.saveAndFlush(quiz), questionCount);
    }

    @Transactional
    public void delete(UUID quizId) {
        Quiz quiz = findOrThrow(quizId);
        if (quiz.isLocked()) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Quiz is locked");
        }
        quizzes.deleteById(quizId);
    }

    Quiz findOrThrow(UUID quizId) {
        return quizzes.findById(quizId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Quiz not found"));
    }

    private Lesson resolveLesson(UUID courseId, UUID lessonId) {
        if (lessonId == null) return null;
        Lesson lesson = lessons.findById(lessonId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Lesson not found"));
        if (!lesson.getModule().getCourse().getId().equals(courseId)) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Lesson does not belong to this course");
        }
        return lesson;
    }

    private CourseModule resolveModule(UUID courseId, UUID moduleId) {
        if (moduleId == null) return null;
        CourseModule module = modules.findById(moduleId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Module not found"));
        if (!module.getCourse().getId().equals(courseId)) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Module does not belong to this course");
        }
        return module;
    }

    private static void enforceAttemptPolicy(Quiz quiz, Integer requestedMaxAttempts) {
        if (quiz.getQuizType() == QuizType.PRE_TEST || quiz.getQuizType() == QuizType.MASS_EXAM) {
            if (requestedMaxAttempts != null && requestedMaxAttempts != 1) {
                throw new BusinessException(ErrorCode.VALIDATION_FAILED,
                        "Pre-tests and mass exams allow one attempt only");
            }
            quiz.setMaxAttempts(1);
        }
    }

    private void applyFields(Quiz quiz, String title, String description, Integer timeLimitSeconds,
                             Instant deadline, Integer maxAttempts,
                             QuizGradingPolicy gradingPolicy, Boolean randomizeQuestions,
                             Boolean randomizeAnswers, Boolean showScore, Boolean showCorrectAnswers,
                             Integer randomQuestionCount, QuizType quizType,
                             BigDecimal weightPercent, Instant startTime, Instant endTime) {
        if (startTime != null && endTime != null && !startTime.isBefore(endTime)) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "startTime must be before endTime");
        }
        quiz.setTitle(title);
        quiz.setDescription(description);
        quiz.setTimeLimitSeconds(timeLimitSeconds);
        quiz.setDeadline(deadline);
        quiz.setStartTime(startTime);
        quiz.setEndTime(endTime);
        if (gradingPolicy != null) quiz.setGradingPolicy(gradingPolicy);
        if (randomizeQuestions != null) quiz.setRandomizeQuestions(randomizeQuestions);
        if (randomizeAnswers != null) quiz.setRandomizeAnswers(randomizeAnswers);
        if (showScore != null) quiz.setShowScore(showScore);
        if (showCorrectAnswers != null) quiz.setShowCorrectAnswers(showCorrectAnswers);
        quiz.setRandomQuestionCount(randomQuestionCount);
        if (quizType != null) quiz.setQuizType(quizType);
        QuizType effectiveType = quiz.getQuizType();
        if (effectiveType == QuizType.PRE_TEST || effectiveType == QuizType.MASS_EXAM) {
            quiz.setMaxAttempts(1);
        } else if (maxAttempts != null) {
            quiz.setMaxAttempts(maxAttempts);
        }
        quiz.setWeightPercent(weightPercent);
    }
}
