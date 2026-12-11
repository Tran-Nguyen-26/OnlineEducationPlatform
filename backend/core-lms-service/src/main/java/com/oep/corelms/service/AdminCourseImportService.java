package com.oep.corelms.service;

import com.oep.corelms.dto.admin.ImportStructureRequest;
import com.oep.corelms.dto.admin.ImportStructureResponse;
import com.oep.corelms.repository.CourseModuleRepository;
import com.oep.corelms.repository.CourseRepository;
import com.oep.corelms.repository.LearningOutcomeRepository;
import com.oep.corelms.repository.LessonCompletionRuleRepository;
import com.oep.corelms.repository.LessonContentRepository;
import com.oep.corelms.repository.LessonRepository;
import com.oep.corelms.repository.UserRepository;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.course.CourseModule;
import com.oep.coremodel.entity.course.LearningOutcome;
import com.oep.coremodel.entity.course.Lesson;
import com.oep.coremodel.entity.course.LessonCompletionRule;
import com.oep.coremodel.entity.course.LessonContent;
import com.oep.coremodel.enums.ContentType;
import com.oep.coremodel.enums.UploadStatus;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AdminCourseImportService {

    static final int MAX_MODULES = 100;
    static final int MAX_LESSONS = 500;
    static final int MAX_CONTENTS = 2000;

    private final CourseRepository courses;
    private final LearningOutcomeRepository learningOutcomes;
    private final CourseModuleRepository modules;
    private final LessonRepository lessons;
    private final LessonCompletionRuleRepository completionRules;
    private final LessonContentRepository lessonContents;
    private final UserRepository users;
    private final AuditLogService auditLogService;

    @Autowired(required = false)
    private AiTutorIndexOutbox aiIndexOutbox;

    @Transactional
    public ImportStructureResponse importStructure(UUID courseId, UUID adminId, ImportStructureRequest request) {
        Course course = courses.findById(courseId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Course not found"));

        if (request == null || request.modules() == null || request.modules().isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Cần ít nhất 1 chương (module) để nhập cấu trúc");
        }
        validateCaps(request.modules());

        Map<String, LearningOutcome> loByCode = new HashMap<>();
        for (LearningOutcome existing : learningOutcomes.findByCourse_IdOrderByPositionAsc(courseId)) {
            loByCode.put(normalizeCode(existing.getCode()), existing);
        }

        int createdOutcomes = 0;
        int skippedDuplicates = 0;
        if (request.learningOutcomes() != null) {
            int nextLoPos = loByCode.size();
            for (ImportStructureRequest.LearningOutcomeItem loItem : request.learningOutcomes()) {
                String code = loItem.code().trim();
                String key = normalizeCode(code);
                if (loByCode.containsKey(key)) {
                    skippedDuplicates++;
                    continue;
                }
                LearningOutcome lo = new LearningOutcome();
                lo.setCourse(course);
                lo.setCode(code);
                lo.setTitle(loItem.title().trim());
                lo.setDescription(loItem.description());
                lo.setBloomLevel(loItem.bloomLevel());
                lo.setPosition(loItem.position() != null ? loItem.position() : nextLoPos);
                nextLoPos++;
                LearningOutcome saved = learningOutcomes.save(lo);
                loByCode.put(key, saved);
                createdOutcomes++;
            }
        }

        int createdModules = 0;
        int createdLessons = 0;
        int createdContents = 0;
        var creator = users.getReferenceById(adminId);

        List<ImportStructureRequest.ModuleItem> modItems = request.modules();
        for (int mIdx = 0; mIdx < modItems.size(); mIdx++) {
            ImportStructureRequest.ModuleItem modItem = modItems.get(mIdx);
            CourseModule module = new CourseModule();
            module.setCourse(course);
            module.setTitle(modItem.title().trim());
            module.setDescription(modItem.description());
            module.setPosition(modItem.position() != null ? modItem.position() : mIdx);
            CourseModule savedModule = modules.save(module);
            createdModules++;

            List<ImportStructureRequest.LessonItem> lessonItems = modItem.lessons() == null ? List.of() : modItem.lessons();
            for (int lIdx = 0; lIdx < lessonItems.size(); lIdx++) {
                ImportStructureRequest.LessonItem lessonItem = lessonItems.get(lIdx);
                Lesson lesson = new Lesson();
                lesson.setModule(savedModule);
                lesson.setTitle(lessonItem.title().trim());
                lesson.setDescription(lessonItem.description());
                lesson.setPosition(lessonItem.position() != null ? lessonItem.position() : lIdx);
                lesson.setRequired(lessonItem.required() == null || lessonItem.required());
                lesson.setLearningOutcome(resolveLoByCode(loByCode, lessonItem.learningOutcomeCode()));
                Lesson savedLesson = lessons.save(lesson);
                createdLessons++;

                LessonCompletionRule rule = new LessonCompletionRule();
                rule.setLesson(savedLesson);
                rule.setMinVideoPercentage(BigDecimal.valueOf(80));
                rule.setRequireQuiz(true);
                completionRules.save(rule);

                List<ImportStructureRequest.ContentItem> contentItems =
                        lessonItem.contents() == null ? List.of() : lessonItem.contents();
                for (int cIdx = 0; cIdx < contentItems.size(); cIdx++) {
                    ImportStructureRequest.ContentItem cItem = contentItems.get(cIdx);
                    LessonContent lc = new LessonContent();
                    lc.setLesson(savedLesson);
                    lc.setContentType(cItem.contentType());
                    lc.setTitle(cItem.title());
                    lc.setPosition(cItem.position() != null ? cItem.position() : cIdx);
                    lc.setCreatedBy(creator);
                    lc.setLearningOutcome(resolveLoByCode(loByCode, cItem.learningOutcomeCode()));

                    if (cItem.contentType() == ContentType.TEXT) {
                        if (cItem.textContent() == null || cItem.textContent().isBlank()) {
                            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "textContent is required for TEXT content");
                        }
                        lc.setTextContent(cItem.textContent());
                        lc.setUploadStatus(UploadStatus.AVAILABLE);
                    } else if (cItem.contentType() == ContentType.LINK) {
                        if (cItem.externalUrl() == null || cItem.externalUrl().isBlank()) {
                            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "externalUrl is required for LINK content");
                        }
                        lc.setExternalUrl(cItem.externalUrl());
                        lc.setUploadStatus(UploadStatus.AVAILABLE);
                    } else {
                        lc.setUploadStatus(UploadStatus.PENDING);
                    }

                    LessonContent savedContent = lessonContents.save(lc);
                    createdContents++;
                    if (aiIndexOutbox != null) {
                        aiIndexOutbox.publishIfEligible(savedContent);
                    }
                }
            }
        }

        auditLogService.record(adminId, "IMPORT_COURSE_STRUCTURE", "COURSE", courseId, Map.of(
                "createdOutcomes", createdOutcomes,
                "createdModules", createdModules,
                "createdLessons", createdLessons,
                "createdContents", createdContents,
                "skippedDuplicates", skippedDuplicates));

        return new ImportStructureResponse(createdOutcomes, createdModules, createdLessons, createdContents, skippedDuplicates);
    }

    private static void validateCaps(List<ImportStructureRequest.ModuleItem> moduleItems) {
        if (moduleItems.size() > MAX_MODULES) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Tối đa " + MAX_MODULES + " chương mỗi lần nhập");
        }
        int totalLessons = 0;
        int totalContents = 0;
        for (ImportStructureRequest.ModuleItem mod : moduleItems) {
            List<ImportStructureRequest.LessonItem> lessonItems = mod.lessons() == null ? List.of() : mod.lessons();
            totalLessons += lessonItems.size();
            if (totalLessons > MAX_LESSONS) {
                throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Tối đa " + MAX_LESSONS + " bài học mỗi lần nhập");
            }
            for (ImportStructureRequest.LessonItem lesson : lessonItems) {
                if (lesson.contents() != null) {
                    totalContents += lesson.contents().size();
                    if (totalContents > MAX_CONTENTS) {
                        throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Tối đa " + MAX_CONTENTS + " học liệu mỗi lần nhập");
                    }
                }
            }
        }
    }

    private static LearningOutcome resolveLoByCode(Map<String, LearningOutcome> loByCode, String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        LearningOutcome lo = loByCode.get(normalizeCode(code));
        if (lo == null) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED,
                    "Không tìm thấy chuẩn đầu ra với mã: " + code.trim());
        }
        return lo;
    }

    private static String normalizeCode(String code) {
        return code.trim().toLowerCase(Locale.ROOT);
    }
}
