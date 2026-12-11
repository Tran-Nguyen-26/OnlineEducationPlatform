package com.oep.corelms.service;

import com.oep.corelms.dto.admin.CreateLessonRequest;
import com.oep.corelms.dto.admin.LessonResponse;
import com.oep.corelms.dto.admin.UpdateLessonRequest;
import com.oep.corelms.repository.CourseModuleRepository;
import com.oep.corelms.repository.LessonCompletionRuleRepository;
import com.oep.corelms.repository.LessonContentRepository;
import com.oep.corelms.repository.LessonRepository;
import com.oep.coremodel.entity.course.CourseModule;
import com.oep.coremodel.entity.course.Lesson;
import com.oep.coremodel.entity.course.LessonCompletionRule;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AdminLessonService {

    private final CourseModuleRepository modules;
    private final LessonRepository lessons;
    private final LessonContentRepository lessonContents;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private LessonCompletionRuleRepository completionRules;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private AdminLearningOutcomeService learningOutcomeService;

    @Transactional
    public LessonResponse create(UUID moduleId, CreateLessonRequest request) {
        CourseModule module = modules.findById(moduleId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Module not found"));
        Lesson lesson = new Lesson();
        lesson.setModule(module);
        lesson.setTitle(request.title());
        lesson.setDescription(request.description());
        lesson.setPosition(request.position());
        lesson.setRequired(request.required());
        if (learningOutcomeService != null && request.learningOutcomeId() != null) {
            lesson.setLearningOutcome(learningOutcomeService.resolveForCourse(module.getCourse().getId(), request.learningOutcomeId()));
        }
        Lesson saved = lessons.saveAndFlush(lesson);
        if (completionRules != null) {
            LessonCompletionRule rule = new LessonCompletionRule();
            rule.setLesson(saved);
            rule.setMinVideoPercentage(java.math.BigDecimal.valueOf(80));
            rule.setRequireQuiz(true);
            completionRules.save(rule);
        }
        return LessonResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public List<LessonResponse> list(UUID moduleId) {
        return lessons.findByModule_IdOrderByPositionAsc(moduleId).stream().map(LessonResponse::from).toList();
    }

    @Transactional
    public LessonResponse update(UUID lessonId, UpdateLessonRequest request) {
        Lesson lesson = findOrThrow(lessonId);
        lesson.setTitle(request.title());
        lesson.setDescription(request.description());
        lesson.setPosition(request.position());
        lesson.setRequired(request.required());
        if (learningOutcomeService != null) {
            lesson.setLearningOutcome(learningOutcomeService.resolveForCourse(
                    lesson.getModule().getCourse().getId(), request.learningOutcomeId()));
        }
        return LessonResponse.from(lessons.saveAndFlush(lesson));
    }

    @Transactional
    public List<LessonResponse> reorder(UUID moduleId, List<UUID> orderedIds) {
        if (!modules.existsById(moduleId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "Module not found");
        }
        List<Lesson> existing = lessons.findByModule_IdOrderByPositionAsc(moduleId);
        ReorderHelper.applyOrder(existing, orderedIds, Lesson::getId, Lesson::setPosition,
                "Bài học không thuộc chương này");
        lessons.saveAllAndFlush(existing);
        return lessons.findByModule_IdOrderByPositionAsc(moduleId).stream().map(LessonResponse::from).toList();
    }

    @Transactional
    public void delete(UUID lessonId) {
        findOrThrow(lessonId);
        if (lessonContents.countByLesson_Id(lessonId) > 0) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Lesson still has content; remove it first");
        }
        if (completionRules != null) {
            completionRules.findByLesson_Id(lessonId).ifPresent(completionRules::delete);
        }
        try {
            lessons.deleteById(lessonId);
            lessons.flush();
        } catch (org.springframework.dao.DataIntegrityViolationException ex) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION,
                    "Bài học đang được tham chiếu bởi quiz, bài tập, tiến độ hoặc hỏi đáp nên không thể xóa");
        }
    }

    private Lesson findOrThrow(UUID lessonId) {
        return lessons.findById(lessonId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Lesson not found"));
    }
}
