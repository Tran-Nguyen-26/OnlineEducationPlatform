package com.oep.corelms.service;

import com.oep.corelms.repository.EnrollmentRepository;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.enums.EnrollmentStatus;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.UUID;

/** Shared guard: a student may only view/interact with a course's content while actively enrolled in it. */
@Service
@RequiredArgsConstructor
public class EnrollmentAccessService {

    private final EnrollmentRepository enrollments;

    public Enrollment requireActiveEnrollment(UUID courseId, UUID studentId) {
        Enrollment enrollment = enrollments.findByCourseIdAndStudentId(courseId, studentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_ENROLLED, "Not enrolled in this course"));
        Instant now = Instant.now();
        if (enrollment.getStatus() == EnrollmentStatus.ARCHIVED_STATIC
                || (enrollment.getStatus() == EnrollmentStatus.ACTIVE && enrollment.isAccessExpired(now))) {
            throw new BusinessException(ErrorCode.ACCESS_EXPIRED,
                    "Thời hạn truy cập khóa học đã kết thúc — tài khoản đang ở chế độ lưu trữ tĩnh (chỉ đọc)");
        }
        if (enrollment.getStatus() != EnrollmentStatus.ACTIVE) {
            throw new BusinessException(ErrorCode.NOT_ENROLLED, "Enrollment is not active");
        }
        return enrollment;
    }

    /** Read access (outline, files) stays open for ACTIVE, COMPLETED, and ARCHIVED_STATIC enrollments. */
    public Enrollment requireReadableEnrollment(UUID courseId, UUID studentId) {
        Enrollment enrollment = enrollments.findByCourseIdAndStudentId(courseId, studentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_ENROLLED, "Not enrolled in this course"));
        if (enrollment.getStatus() != EnrollmentStatus.ACTIVE
                && enrollment.getStatus() != EnrollmentStatus.COMPLETED
                && enrollment.getStatus() != EnrollmentStatus.ARCHIVED_STATIC) {
            throw new BusinessException(ErrorCode.NOT_ENROLLED, "Enrollment is not active");
        }
        return enrollment;
    }

    /** Progress can only change while the course is running (between its start and end dates, when set). */
    public void requireRunning(com.oep.coremodel.entity.course.Course course) {
        switch (course.currentPhase()) {
            case UPCOMING -> throw new BusinessException(ErrorCode.COURSE_NOT_OPEN, "Khóa học chưa bắt đầu");
            case ENDED -> throw new BusinessException(ErrorCode.COURSE_NOT_OPEN, "Khóa học đã kết thúc — chỉ có thể xem lại");
            default -> { }
        }
    }
}
