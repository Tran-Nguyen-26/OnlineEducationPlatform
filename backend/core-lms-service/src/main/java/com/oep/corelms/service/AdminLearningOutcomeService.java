package com.oep.corelms.service;

import com.oep.corelms.dto.admin.CreateLearningOutcomeRequest;
import com.oep.corelms.dto.admin.LearningOutcomeResponse;
import com.oep.corelms.dto.admin.UpdateLearningOutcomeRequest;
import com.oep.corelms.repository.CourseRepository;
import com.oep.corelms.repository.LearningOutcomeRepository;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.course.LearningOutcome;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AdminLearningOutcomeService {

    private final CourseRepository courses;
    private final LearningOutcomeRepository learningOutcomes;

    @Transactional(readOnly = true)
    public List<LearningOutcomeResponse> list(UUID courseId) {
        if (!courses.existsById(courseId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "Course not found");
        }
        return learningOutcomes.findByCourse_IdOrderByPositionAsc(courseId).stream()
                .map(LearningOutcomeResponse::from)
                .toList();
    }

    @Transactional
    public LearningOutcomeResponse create(UUID courseId, CreateLearningOutcomeRequest request) {
        Course course = courses.findById(courseId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Course not found"));
        String code = request.code().trim();
        if (learningOutcomes.existsByCourse_IdAndCodeIgnoreCase(courseId, code)) {
            throw new BusinessException(ErrorCode.NAME_ALREADY_EXISTS, "Mã chuẩn đầu ra đã tồn tại trong khóa học");
        }

        LearningOutcome lo = new LearningOutcome();
        lo.setCourse(course);
        lo.setCode(code);
        lo.setTitle(request.title().trim());
        lo.setDescription(request.description());
        lo.setBloomLevel(request.bloomLevel());
        lo.setPosition(request.position() != null ? request.position() : (int) learningOutcomes.countByCourse_Id(courseId));
        return LearningOutcomeResponse.from(learningOutcomes.saveAndFlush(lo));
    }

    @Transactional
    public LearningOutcomeResponse update(UUID courseId, UUID loId, UpdateLearningOutcomeRequest request) {
        LearningOutcome lo = learningOutcomes.findByIdAndCourse_Id(loId, courseId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Learning outcome not found"));

        if (request.code() != null) {
            String code = request.code().trim();
            if (code.isBlank()) {
                throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Mã chuẩn đầu ra không được để trống");
            }
            learningOutcomes.findByCourse_IdAndCodeIgnoreCase(courseId, code)
                    .filter(existing -> !existing.getId().equals(loId))
                    .ifPresent(existing -> {
                        throw new BusinessException(ErrorCode.NAME_ALREADY_EXISTS, "Mã chuẩn đầu ra đã tồn tại trong khóa học");
                    });
            lo.setCode(code);
        }
        if (request.title() != null) {
            String title = request.title().trim();
            if (title.isBlank()) {
                throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Tiêu đề chuẩn đầu ra không được để trống");
            }
            lo.setTitle(title);
        }
        if (request.description() != null) {
            lo.setDescription(request.description());
        }
        if (request.bloomLevel() != null) {
            lo.setBloomLevel(request.bloomLevel());
        }
        if (request.position() != null) {
            lo.setPosition(request.position());
        }
        return LearningOutcomeResponse.from(learningOutcomes.saveAndFlush(lo));
    }

    @Transactional
    public void delete(UUID courseId, UUID loId) {
        LearningOutcome lo = learningOutcomes.findByIdAndCourse_Id(loId, courseId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Learning outcome not found"));
        learningOutcomes.delete(lo);
        learningOutcomes.flush();
    }

    @Transactional
    public List<LearningOutcomeResponse> reorder(UUID courseId, List<UUID> orderedIds) {
        if (!courses.existsById(courseId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "Course not found");
        }
        List<LearningOutcome> existing = learningOutcomes.findByCourse_IdOrderByPositionAsc(courseId);
        ReorderHelper.applyOrder(existing, orderedIds, LearningOutcome::getId, LearningOutcome::setPosition,
                "Chuẩn đầu ra không thuộc khóa học này");
        learningOutcomes.saveAllAndFlush(existing);
        return learningOutcomes.findByCourse_IdOrderByPositionAsc(courseId).stream()
                .map(LearningOutcomeResponse::from)
                .toList();
    }

    /** Resolves an optional learningOutcomeId and verifies it belongs to {@code courseId}. */
    public LearningOutcome resolveForCourse(UUID courseId, UUID learningOutcomeId) {
        if (learningOutcomeId == null) {
            return null;
        }
        return learningOutcomes.findByIdAndCourse_Id(learningOutcomeId, courseId)
                .orElseThrow(() -> new BusinessException(ErrorCode.VALIDATION_FAILED,
                        "Learning outcome does not belong to this course"));
    }
}
