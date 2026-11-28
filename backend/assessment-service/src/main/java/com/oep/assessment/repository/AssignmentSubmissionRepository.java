package com.oep.assessment.repository;

import com.oep.coremodel.entity.assignment.AssignmentSubmission;
import com.oep.coremodel.enums.AssignmentStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AssignmentSubmissionRepository extends JpaRepository<AssignmentSubmission, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from AssignmentSubmission s where s.id = :id")
    Optional<AssignmentSubmission> findByIdForUpdate(@Param("id") UUID id);

    Optional<AssignmentSubmission> findByAssignment_IdAndEnrollment_Id(UUID assignmentId, UUID enrollmentId);
    List<AssignmentSubmission> findByAssignment_IdOrderBySubmittedAtDesc(UUID assignmentId);

    List<AssignmentSubmission> findByAssignment_Course_IdInAndStatusInOrderBySubmittedAtAsc(Collection<UUID> courseIds, Collection<AssignmentStatus> statuses);

    List<AssignmentSubmission> findByStatusInOrderBySubmittedAtAsc(Collection<AssignmentStatus> statuses);
}
