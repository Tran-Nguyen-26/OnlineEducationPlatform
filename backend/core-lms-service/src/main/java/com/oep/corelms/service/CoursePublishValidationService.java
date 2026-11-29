package com.oep.corelms.service;

import com.oep.corelms.dto.admin.PublishValidationItem;
import com.oep.corelms.dto.admin.PublishValidationResponse;
import com.oep.corelms.repository.AssignmentRepository;
import com.oep.corelms.repository.CourseInstructorRepository;
import com.oep.corelms.repository.CourseModuleRepository;
import com.oep.corelms.repository.CourseRepository;
import com.oep.corelms.repository.LearningOutcomeRepository;
import com.oep.corelms.repository.LessonContentRepository;
import com.oep.corelms.repository.LessonRepository;
import com.oep.corelms.repository.QuizQuestionRepository;
import com.oep.corelms.repository.QuizRepository;
import com.oep.coremodel.entity.assignment.Assignment;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.course.LearningOutcome;
import com.oep.coremodel.entity.course.Lesson;
import com.oep.coremodel.entity.course.LessonContent;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.entity.quiz.QuizQuestion;
import com.oep.coremodel.enums.QuestionType;
import com.oep.coremodel.enums.QuizType;
import com.oep.coremodel.enums.UploadStatus;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Two-layer readiness check before publishing a course (Layer 1: structure/weights/graders, Layer 2: LO coverage). */
@Service
@RequiredArgsConstructor
public class CoursePublishValidationService {

    private static final BigDecimal HUNDRED = new BigDecimal("100.00");
    private static final BigDecimal TOLERANCE = new BigDecimal("0.01");

    private final CourseRepository courses;
    private final CourseModuleRepository modules;
    private final LessonRepository lessons;
    private final LessonContentRepository lessonContents;
    private final QuizRepository quizzes;
    private final QuizQuestionRepository quizQuestions;
    private final AssignmentRepository assignments;
    private final CourseInstructorRepository courseInstructors;
    private final LearningOutcomeRepository learningOutcomes;

    @Transactional(readOnly = true)
    public PublishValidationResponse validate(UUID courseId) {
        Course course = courses.findById(courseId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Course not found"));

        List<PublishValidationItem> items = new ArrayList<>();

        // Layer 1 (a): >=1 module, >=1 lesson, >=1 AVAILABLE content
        var courseModules = modules.findByCourse_IdOrderByPositionAsc(courseId);
        if (courseModules.isEmpty()) {
            items.add(error("COURSE_NO_MODULES", "Khóa học phải có ít nhất 1 chương (module)", "COURSE", courseId));
        }
        List<Lesson> courseLessons = lessons.findByModule_Course_Id(courseId);
        if (courseLessons.isEmpty()) {
            items.add(error("COURSE_NO_LESSONS", "Khóa học phải có ít nhất 1 bài học", "COURSE", courseId));
        }
        List<LessonContent> courseContents = lessonContents.findByLesson_Module_Course_Id(courseId);
        long availableContents = courseContents.stream()
                .filter(c -> c.getUploadStatus() == UploadStatus.AVAILABLE)
                .count();
        if (availableContents == 0) {
            items.add(error("COURSE_NO_AVAILABLE_CONTENT",
                    "Khóa học phải có ít nhất 1 học liệu ở trạng thái sẵn sàng (AVAILABLE)", "COURSE", courseId));
        }

        // Layer 1 (b): Official graded items (POST_TEST / MASS_EXAM quizzes + assignments) weights
        List<Quiz> officialQuizzes = quizzes.findByCourse_IdOrderByCreatedAtDesc(courseId).stream()
                .filter(Quiz::isOfficialGraded)
                .toList();
        List<Assignment> courseAssignments = assignments.findByCourse_IdOrderByCreatedAtDesc(courseId);
        validateOfficialWeights(courseId, officialQuizzes, courseAssignments, items);

        // Layer 1 (c): >=2 distinct ACTIVE instructors if any Assignment or ESSAY question exists
        List<QuizQuestion> courseQuizQuestions = quizQuestions.findByQuiz_Course_Id(courseId);
        boolean hasEssayQuestion = courseQuizQuestions.stream()
                .anyMatch(qq -> qq.getQuestion().getQuestionType() == QuestionType.ESSAY);
        if (!courseAssignments.isEmpty() || hasEssayQuestion) {
            long activeInstructors = courseInstructors.countDistinctActiveInstructorsForCourseOrSubject(
                    courseId, course.getSubject().getId());
            if (activeInstructors < 2) {
                items.add(error("INSUFFICIENT_INSTRUCTORS",
                        "Khóa học có bài tập hoặc câu tự luận cần ít nhất 2 giảng viên ACTIVE (gán cho khóa học hoặc thuộc cùng môn học)",
                        "COURSE", courseId));
            }
        }

        // Layer 2: Learning Outcome coverage (only when course defines >=1 LearningOutcome)
        List<LearningOutcome> outcomes = learningOutcomes.findByCourse_IdOrderByPositionAsc(courseId);
        if (!outcomes.isEmpty()) {
            validateLearningOutcomes(outcomes, courseLessons, courseContents, courseQuizQuestions, items);
        }

        List<PublishValidationItem> errors = items.stream().filter(i -> "ERROR".equals(i.severity())).toList();
        List<PublishValidationItem> warnings = items.stream().filter(i -> "WARNING".equals(i.severity())).toList();
        boolean valid = errors.isEmpty();
        return new PublishValidationResponse(valid, valid, items, errors, warnings);
    }

    private void validateOfficialWeights(UUID courseId, List<Quiz> officialQuizzes,
                                         List<Assignment> courseAssignments, List<PublishValidationItem> items) {
        if (officialQuizzes.isEmpty() && courseAssignments.isEmpty()) {
            return;
        }
        int withWeight = 0;
        int missingWeight = 0;
        BigDecimal sum = BigDecimal.ZERO;

        for (Quiz q : officialQuizzes) {
            if (q.getWeightPercent() != null) {
                withWeight++;
                sum = sum.add(q.getWeightPercent());
            } else {
                missingWeight++;
            }
        }
        for (Assignment a : courseAssignments) {
            if (a.getWeightPercent() != null) {
                withWeight++;
                sum = sum.add(a.getWeightPercent());
            } else {
                missingWeight++;
            }
        }

        if (withWeight == 0) {
            items.add(warning("WEIGHT_NOT_CONFIGURED",
                    "Chưa cấu hình tỷ trọng (weightPercent) cho các bài kiểm tra chính thức; hệ thống sẽ áp dụng quy tắc mặc định",
                    "COURSE", courseId));
            return;
        }

        if (missingWeight > 0) {
            for (Quiz q : officialQuizzes) {
                if (q.getWeightPercent() == null) {
                    items.add(error("WEIGHT_MISSING",
                            "Bài kiểm tra '" + q.getTitle() + "' chưa có tỷ trọng (weightPercent)",
                            "QUIZ", q.getId()));
                }
            }
            for (Assignment a : courseAssignments) {
                if (a.getWeightPercent() == null) {
                    items.add(error("WEIGHT_MISSING",
                            "Bài tập '" + a.getTitle() + "' chưa có tỷ trọng (weightPercent)",
                            "ASSIGNMENT", a.getId()));
                }
            }
            if (sum.subtract(HUNDRED).compareTo(TOLERANCE) > 0) {
                items.add(error("WEIGHT_SUM_INVALID",
                        "Tổng tỷ trọng các bài đánh giá chính thức vượt quá 100.00% (hiện tại: " + sum + "%)",
                        "COURSE", courseId));
            }
            return;
        }

        if (sum.subtract(HUNDRED).abs().compareTo(TOLERANCE) > 0) {
            items.add(error("WEIGHT_SUM_INVALID",
                    "Tổng tỷ trọng các bài đánh giá chính thức phải bằng 100.00% (hiện tại: " + sum + "%)",
                    "COURSE", courseId));
        }
    }

    private void validateLearningOutcomes(List<LearningOutcome> outcomes,
                                          List<Lesson> courseLessons,
                                          List<LessonContent> courseContents,
                                          List<QuizQuestion> courseQuizQuestions,
                                          List<PublishValidationItem> items) {
        Set<UUID> loIdsWithContent = new HashSet<>();
        for (Lesson lesson : courseLessons) {
            if (lesson.getLearningOutcome() != null) {
                loIdsWithContent.add(lesson.getLearningOutcome().getId());
            }
        }
        for (LessonContent content : courseContents) {
            if (content.getLearningOutcome() != null) {
                loIdsWithContent.add(content.getLearningOutcome().getId());
            }
        }

        Map<UUID, Set<UUID>> miniQuizQuestions = new HashMap<>();
        Map<UUID, Set<UUID>> officialQuestions = new HashMap<>();
        for (QuizQuestion qq : courseQuizQuestions) {
            if (qq.getQuestion().getLearningOutcome() == null) {
                continue;
            }
            UUID loId = qq.getQuestion().getLearningOutcome().getId();
            UUID qId = qq.getQuestion().getId();
            if (qq.getQuiz().getQuizType() == QuizType.MINI_QUIZ) {
                miniQuizQuestions.computeIfAbsent(loId, k -> new HashSet<>()).add(qId);
            } else if (qq.getQuiz().isOfficialGraded()) {
                officialQuestions.computeIfAbsent(loId, k -> new HashSet<>()).add(qId);
            }
        }

        for (LearningOutcome lo : outcomes) {
            UUID loId = lo.getId();
            if (!loIdsWithContent.contains(loId)) {
                items.add(error("LO_MISSING_CONTENT",
                        "Chuẩn đầu ra " + lo.getCode() + " cần gắn với ít nhất 1 bài học hoặc học liệu",
                        "LEARNING_OUTCOME", loId));
            }
            if (miniQuizQuestions.getOrDefault(loId, Set.of()).size() < 3) {
                items.add(error("LO_INSUFFICIENT_MINI_QUIZ_QUESTIONS",
                        "Chuẩn đầu ra " + lo.getCode() + " cần ít nhất 3 câu hỏi luyện tập (MINI_QUIZ)",
                        "LEARNING_OUTCOME", loId));
            }
            if (officialQuestions.getOrDefault(loId, Set.of()).isEmpty()) {
                items.add(error("LO_MISSING_OFFICIAL_QUESTION",
                        "Chuẩn đầu ra " + lo.getCode() + " cần ít nhất 1 câu hỏi trong bài đánh giá chính thức (POST_TEST/MASS_EXAM)",
                        "LEARNING_OUTCOME", loId));
            }
        }
    }

    private static PublishValidationItem error(String code, String message, String targetType, UUID targetId) {
        return new PublishValidationItem(code, "ERROR", message, targetType, targetId);
    }

    private static PublishValidationItem warning(String code, String message, String targetType, UUID targetId) {
        return new PublishValidationItem(code, "WARNING", message, targetType, targetId);
    }
}
