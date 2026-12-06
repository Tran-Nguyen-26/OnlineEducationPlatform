package com.oep.assessment.repository;

import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.enums.EnrollmentStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EnrollmentRepository extends JpaRepository<Enrollment, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Enrollment e where e.id = :id")
    Optional<Enrollment> findByIdForUpdate(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Enrollment e where e.course.id = :courseId and e.student.id = :studentId")
    Optional<Enrollment> findByCourseIdAndStudentIdForUpdate(
            @Param("courseId") UUID courseId,
            @Param("studentId") UUID studentId);

    Optional<Enrollment> findByCourseIdAndStudentId(UUID courseId, UUID studentId);

    List<Enrollment> findByCourse_IdAndStatus(UUID courseId, EnrollmentStatus status);

    List<Enrollment> findByCourse_IdAndStatusIn(UUID courseId, Collection<EnrollmentStatus> statuses);
}
