package com.oep.assessment.controller;

import com.oep.assessment.dto.RubricCriterionResponse;
import com.oep.assessment.repository.AssignmentRepository;
import com.oep.assessment.repository.AssignmentRubricCriterionRepository;
import com.oep.assessment.repository.CourseInstructorRepository;
import com.oep.assessment.repository.EnrollmentRepository;
import com.oep.assessment.repository.GradeAppealRepository;
import com.oep.coremodel.entity.assignment.Assignment;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.enums.EnrollmentStatus;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class AssignmentRubricReadController {

    private final AssignmentRepository assignments;
    private final AssignmentRubricCriterionRepository rubricCriteria;
    private final CourseInstructorRepository courseInstructors;
    private final EnrollmentRepository enrollments;
    private final GradeAppealRepository appeals;

    @GetMapping("/api/assignments/{assignmentId}/rubric")
    @Transactional(readOnly = true)
    public List<RubricCriterionResponse> getRubric(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID assignmentId) {
        Assignment assignment = assignments.findById(assignmentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Assignment not found"));
        UUID courseId = assignment.getCourse().getId();
        UUID subjectId = assignment.getCourse().getSubject().getId();
        UUID userId = UUID.fromString(jwt.getSubject());
        String role = jwt.getClaimAsString("role");

        if ("ADMIN".equals(role)) {
            // always allowed
        } else if ("INSTRUCTOR".equals(role)) {
            boolean assignedToCourse = courseInstructors.existsByCourse_IdAndInstructor_Id(courseId, userId);
            boolean sameSubjectOpenAppeal = courseInstructors.existsByCourse_Subject_IdAndInstructor_Id(subjectId, userId)
                    && appeals.existsOpenAssignmentAppeal(assignmentId);
            if (!assignedToCourse && !sameSubjectOpenAppeal) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "You are not assigned to this course");
            }
        } else {
            Enrollment enrollment = enrollments.findByCourseIdAndStudentId(courseId, userId)
                    .orElseThrow(() -> new BusinessException(ErrorCode.NOT_ENROLLED, "Not enrolled in this course"));
            if (enrollment.getStatus() != EnrollmentStatus.ACTIVE
                    && enrollment.getStatus() != EnrollmentStatus.COMPLETED
                    && enrollment.getStatus() != EnrollmentStatus.ARCHIVED_STATIC) {
                throw new BusinessException(ErrorCode.NOT_ENROLLED, "Enrollment is not active");
            }
        }

        return rubricCriteria.findByAssignment_IdOrderByPositionAsc(assignmentId).stream()
                .map(RubricCriterionResponse::from)
                .toList();
    }
}
