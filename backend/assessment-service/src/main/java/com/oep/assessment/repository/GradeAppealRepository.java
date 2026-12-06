package com.oep.assessment.repository;

import com.oep.coremodel.entity.enrollment.GradeAppeal;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface GradeAppealRepository extends JpaRepository<GradeAppeal, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select g from GradeAppeal g where g.id = :id")
    Optional<GradeAppeal> findByIdForUpdate(@Param("id") UUID id);

    List<GradeAppeal> findByEnrollment_Student_IdOrderByCreatedAtDesc(UUID studentId);

    List<GradeAppeal> findByStatusOrderByCreatedAtAsc(String status);

    List<GradeAppeal> findByCourseIdInOrderByCreatedAtDesc(Collection<UUID> courseIds);

    @Query("select g from GradeAppeal g where g.enrollment.course.subject.id in :subjectIds order by g.createdAt desc")
    List<GradeAppeal> findBySubjectIdsOrderByCreatedAtDesc(@Param("subjectIds") Collection<UUID> subjectIds);

    List<GradeAppeal> findAllByOrderByCreatedAtDesc();

    /** At most one appeal per graded item, whatever its outcome. */
    boolean existsByTargetTypeAndTargetIdAndEnrollment_Id(String targetType, UUID targetId, UUID enrollmentId);

    boolean existsByTargetTypeAndTargetIdAndEnrollment_IdAndStatus(String targetType, UUID targetId, UUID enrollmentId, String status);

    boolean existsByTargetTypeAndTargetIdAndStatus(String targetType, UUID targetId, String status);

    @Query("""
            select case when count(g) > 0 then true else false end
            from GradeAppeal g, AssignmentSubmission s
            where g.targetType = 'ASSIGNMENT_SUBMISSION'
              and g.targetId = s.id
              and s.assignment.id = :assignmentId
              and g.status = 'OPEN'
            """)
    boolean existsOpenAssignmentAppeal(@Param("assignmentId") UUID assignmentId);
}
