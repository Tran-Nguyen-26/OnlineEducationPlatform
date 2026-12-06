package com.oep.corelms.service;

import com.oep.corelms.dto.admin.RubricCriterionRequest;
import com.oep.corelms.dto.admin.RubricCriterionResponse;
import com.oep.corelms.repository.AssignmentRepository;
import com.oep.corelms.repository.AssignmentRubricCriterionRepository;
import com.oep.coremodel.entity.assignment.Assignment;
import com.oep.coremodel.entity.assignment.AssignmentRubricCriterion;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AdminRubricService {

    private static final BigDecimal MAX_POINTS = new BigDecimal("9999.99");

    private final AssignmentRepository assignments;
    private final AssignmentRubricCriterionRepository criteria;

    @Transactional(readOnly = true)
    public List<RubricCriterionResponse> list(UUID assignmentId) {
        if (!assignments.existsById(assignmentId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "Assignment not found");
        }
        return criteria.findByAssignment_IdOrderByPositionAsc(assignmentId).stream()
                .map(RubricCriterionResponse::from)
                .toList();
    }

    @Transactional
    public List<RubricCriterionResponse> replace(UUID assignmentId, List<RubricCriterionRequest> requests) {
        Assignment assignment = assignments.findById(assignmentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Assignment not found"));
        List<RubricCriterionRequest> safeRequests = requests == null ? List.of() : requests;

        for (int i = 0; i < safeRequests.size(); i++) {
            RubricCriterionRequest req = safeRequests.get(i);
            if (req == null || req.title() == null || req.title().isBlank()) {
                throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Tiêu chí rubric #" + (i + 1) + " thiếu tiêu đề");
            }
            if (req.title().trim().length() > 255) {
                throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Tiêu đề tiêu chí rubric vượt quá 255 ký tự");
            }
            if (req.maxPoints() == null || req.maxPoints().signum() <= 0 || req.maxPoints().compareTo(MAX_POINTS) > 0) {
                throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Điểm tối đa của tiêu chí phải lớn hơn 0 và <= 9999.99");
            }
        }

        criteria.deleteByAssignment_Id(assignmentId);
        criteria.flush();

        List<AssignmentRubricCriterion> saved = new ArrayList<>(safeRequests.size());
        for (int i = 0; i < safeRequests.size(); i++) {
            RubricCriterionRequest req = safeRequests.get(i);
            AssignmentRubricCriterion criterion = new AssignmentRubricCriterion();
            criterion.setAssignment(assignment);
            criterion.setTitle(req.title().trim());
            criterion.setDescription(req.description());
            criterion.setMaxPoints(req.maxPoints());
            criterion.setPosition(i);
            saved.add(criterion);
        }
        return criteria.saveAllAndFlush(saved).stream()
                .map(RubricCriterionResponse::from)
                .toList();
    }
}
