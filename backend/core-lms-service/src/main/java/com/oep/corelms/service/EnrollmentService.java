package com.oep.corelms.service;

import com.oep.corelms.dto.student.MyEnrollmentResponse;
import com.oep.corelms.repository.CourseInviteCodeRepository;
import com.oep.corelms.repository.CoursePrerequisiteRepository;
import com.oep.corelms.repository.CourseRepository;
import com.oep.corelms.repository.EnrollmentRepository;
import com.oep.corelms.repository.UserRepository;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.course.CoursePrerequisite;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.registration.CourseInviteCode;
import com.oep.coremodel.enums.CourseLifecycleStatus;
import com.oep.coremodel.enums.EnrollmentStatus;
import com.oep.coremodel.enums.InviteCodeType;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/** Students can only enroll with a valid invite code for the course; the course page itself is always browsable. */
@Service
@RequiredArgsConstructor
public class EnrollmentService {

    private final AuditLogService audit;
    private final CourseRepository courses;
    private final EnrollmentRepository enrollments;
    private final UserRepository users;
    private final CourseInviteCodeRepository inviteCodes;
    private final CoursePrerequisiteRepository coursePrerequisites;
    private final WaitlistService waitlistService;
    private final io.micrometer.core.instrument.MeterRegistry meters;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.oep.corelms.security.InviteCodeAttemptService codeAttempts;

    /** Maps to the response DTO here, still inside the transaction, so course/subject lazy-load safely. */
    @Transactional
    public MyEnrollmentResponse enroll(UUID courseId, UUID studentId, String inviteCode) {
        if (codeAttempts != null) {
            codeAttempts.assertNotLocked(studentId);
        }
        Course course = courses.findByIdForUpdate(courseId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Course not found"));

        if (course.getLifecycleStatus() != CourseLifecycleStatus.PUBLISHED) {
            throw new BusinessException(ErrorCode.COURSE_NOT_OPEN, "Course is not open for enrollment");
        }
        if (course.currentPhase() == com.oep.coremodel.enums.CoursePhase.ENDED) {
            throw new BusinessException(ErrorCode.COURSE_NOT_OPEN, "Khóa học đã kết thúc, không nhận ghi danh");
        }
        Instant now = Instant.now();
        CourseInviteCode ic = inviteCode == null ? null : inviteCodes.findByCodeForUpdate(inviteCode.trim()).orElse(null);
        boolean valid = ic != null && ic.isActive()
                && ic.getCodeType() == InviteCodeType.ENROLLMENT
                && ic.getCourse().getId().equals(courseId)
                && (ic.getExpiresAt() == null || ic.getExpiresAt().isAfter(now))
                && (ic.getMaxUses() == null || ic.getUsedCount() < ic.getMaxUses());
        if (!valid) {
            if (codeAttempts != null) {
                codeAttempts.recordFailure(studentId);
            }
            throw new BusinessException(ErrorCode.INVALID_INVITE_CODE, "Invalid or expired invite code");
        }
        if (codeAttempts != null) {
            codeAttempts.reset(studentId);
        }

        List<CoursePrerequisite> required = coursePrerequisites.findByCourse_Id(courseId);
        List<String> unmet = required.stream()
                .filter(p -> !enrollments.existsByCourseIdAndStudentIdAndStatus(
                        p.getPrerequisiteCourse().getId(), studentId, EnrollmentStatus.COMPLETED))
                .map(p -> p.getPrerequisiteCourse().getTitle())
                .collect(Collectors.toList());
        if (!unmet.isEmpty()) {
            throw new BusinessException(ErrorCode.PREREQUISITE_NOT_MET,
                    "Bạn cần hoàn thành khóa học trước: " + String.join(", ", unmet));
        }

        // (course_id, student_id) is unique: a previously WITHDRAWN/REMOVED row is reactivated in place
        // rather than inserted again; ACTIVE/COMPLETED/WAITLISTED/ARCHIVED_STATIC is a real conflict.
        Optional<Enrollment> existing = enrollments.findByCourseIdAndStudentId(courseId, studentId);
        if (existing.isPresent() && (existing.get().getStatus() == EnrollmentStatus.ACTIVE
                || existing.get().getStatus() == EnrollmentStatus.COMPLETED
                || existing.get().getStatus() == EnrollmentStatus.WAITLISTED
                || existing.get().getStatus() == EnrollmentStatus.ARCHIVED_STATIC)) {
            throw new BusinessException(ErrorCode.ALREADY_ENROLLED, "Already enrolled");
        }
        boolean isFull = course.getCapacity() != null
                && enrollments.countByCourseIdAndStatus(courseId, EnrollmentStatus.ACTIVE) >= course.getCapacity();

        Enrollment e = existing.orElseGet(Enrollment::new);
        e.setCourse(course);
        e.setStudent(users.getReferenceById(studentId));
        e.setInviteCode(ic);
        e.setStatus(isFull ? EnrollmentStatus.WAITLISTED : EnrollmentStatus.ACTIVE);
        e.setEnrolledAt(now);
        e.setCompletedAt(null);
        e.setWithdrawnAt(null);
        e.setRemovedAt(null);
        e.setArchivedAt(null);
        e.setAccessExpiresAt(isFull ? null : course.computeAccessExpiresAt(now));
        Enrollment savedEnrollment = enrollments.save(e);
        ic.setUsedCount(ic.getUsedCount() + 1);
        inviteCodes.save(ic);
        audit.record(studentId, isFull ? "STUDENT_WAITLISTED" : "STUDENT_ENROLL", "COURSE", courseId, null);
        meters.counter("oep.enrollment.created", "status", savedEnrollment.getStatus().name()).increment();
        return MyEnrollmentResponse.from(savedEnrollment);
    }

    /** Extends access period using an EXTENSION invite code; reactivates ARCHIVED_STATIC back to ACTIVE. */
    @Transactional
    public MyEnrollmentResponse extend(UUID enrollmentId, UUID studentId, String code) {
        if (codeAttempts != null) {
            codeAttempts.assertNotLocked(studentId);
        }
        Enrollment e = enrollments.findByIdForUpdate(enrollmentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Enrollment not found"));
        if (!e.getStudent().getId().equals(studentId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Not your enrollment");
        }
        if (e.getStatus() != EnrollmentStatus.ACTIVE && e.getStatus() != EnrollmentStatus.ARCHIVED_STATIC) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION,
                    "Chỉ có thể gia hạn cho ghi danh đang hoạt động hoặc lưu trữ tĩnh");
        }
        Instant now = Instant.now();
        CourseInviteCode ic = (code == null || code.isBlank())
                ? null
                : inviteCodes.findByCodeForUpdate(code.trim()).orElse(null);
        boolean valid = ic != null
                && ic.isActive()
                && ic.getCodeType() == InviteCodeType.EXTENSION
                && ic.getCourse().getId().equals(e.getCourse().getId())
                && (ic.getExpiresAt() == null || ic.getExpiresAt().isAfter(now))
                && (ic.getMaxUses() == null || ic.getUsedCount() < ic.getMaxUses())
                && ic.getExtensionDays() != null
                && ic.getExtensionDays() > 0;
        if (!valid) {
            if (codeAttempts != null) {
                codeAttempts.recordFailure(studentId);
            }
            throw new BusinessException(ErrorCode.INVALID_EXTENSION_CODE, "Mã gia hạn không hợp lệ hoặc đã hết hạn");
        }
        if (codeAttempts != null) {
            codeAttempts.reset(studentId);
        }

        Instant base = (e.getAccessExpiresAt() != null && e.getAccessExpiresAt().isAfter(now))
                ? e.getAccessExpiresAt()
                : now;
        Instant newExpiry = base.plus(ic.getExtensionDays(), ChronoUnit.DAYS);
        e.setAccessExpiresAt(newExpiry);
        if (e.getStatus() == EnrollmentStatus.ARCHIVED_STATIC) {
            e.setStatus(EnrollmentStatus.ACTIVE);
            e.setArchivedAt(null);
        }
        ic.setUsedCount(ic.getUsedCount() + 1);
        inviteCodes.save(ic);
        Enrollment saved = enrollments.save(e);
        audit.record(studentId, "EXTEND_ENROLLMENT", "ENROLLMENT", enrollmentId,
                Map.of("courseId", e.getCourse().getId().toString(),
                        "code", ic.getCode(),
                        "extensionDays", ic.getExtensionDays(),
                        "accessExpiresAt", newExpiry.toString()));
        return MyEnrollmentResponse.from(saved);
    }

    /** A student may withdraw from their own active or waitlisted enrollment at any time; re-entry needs a fresh invite code. */
    @Transactional
    public MyEnrollmentResponse withdraw(UUID enrollmentId, UUID studentId) {
        Enrollment e = enrollments.findById(enrollmentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Enrollment not found"));
        if (!e.getStudent().getId().equals(studentId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Not your enrollment");
        }
        if (e.getStatus() != EnrollmentStatus.ACTIVE && e.getStatus() != EnrollmentStatus.WAITLISTED) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Can only withdraw from an active or waitlisted enrollment");
        }
        boolean wasActive = e.getStatus() == EnrollmentStatus.ACTIVE;
        e.setStatus(EnrollmentStatus.WITHDRAWN);
        e.setWithdrawnAt(Instant.now());
        MyEnrollmentResponse response = MyEnrollmentResponse.from(enrollments.save(e));
        audit.record(studentId, "STUDENT_WITHDRAW", "COURSE", e.getCourse().getId(), null);
        if (wasActive) {
            waitlistService.promoteNext(e.getCourse().getId());
        }
        return response;
    }
}
