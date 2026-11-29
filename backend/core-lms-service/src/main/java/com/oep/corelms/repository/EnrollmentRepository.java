package com.oep.corelms.repository;

import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.enums.EnrollmentStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EnrollmentRepository extends JpaRepository<Enrollment, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Enrollment e where e.id = :id")
    Optional<Enrollment> findByIdForUpdate(@Param("id") UUID id);
    long countByCourseIdAndStatus(UUID courseId, EnrollmentStatus status);
    boolean existsByCourseIdAndStudentId(UUID courseId, UUID studentId);
    boolean existsByCourseIdAndStudentIdAndStatus(UUID courseId, UUID studentId, EnrollmentStatus status);
    Optional<Enrollment> findByCourseIdAndStudentId(UUID courseId, UUID studentId);
    List<Enrollment> findByStudentIdOrderByEnrolledAtDesc(UUID studentId);
    List<Enrollment> findByCourseIdAndStatus(UUID courseId, EnrollmentStatus status);
    long countByStatus(EnrollmentStatus status);
    List<Enrollment> findByCourseIdOrderByEnrolledAtDesc(UUID courseId);
    Optional<Enrollment> findFirstByCourseIdAndStatusOrderByEnrolledAtAsc(UUID courseId, EnrollmentStatus status);

    @Query("select e from Enrollment e where e.status = com.oep.coremodel.enums.EnrollmentStatus.ACTIVE "
            + "and e.accessExpiresAt is not null and e.accessExpiresAt <= :now")
    List<Enrollment> findExpiredActiveEnrollments(@Param("now") Instant now);
}
