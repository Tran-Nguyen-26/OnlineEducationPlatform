package com.oep.assessment.repository;

import com.oep.coremodel.entity.assignment.AssignmentSubmission;
import com.oep.coremodel.enums.AssignmentStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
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

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE assignment_submissions
            SET status = 'CLAIMED',
                claimed_by = :uid,
                claimed_at = :now,
                claim_expires_at = :exp,
                lock_token = :token,
                version = version + 1
            WHERE id = :id
              AND (status IN ('SUBMITTED', 'PENDING_REGRADE')
                   OR (status = 'CLAIMED' AND claim_expires_at <= :now))
            """, nativeQuery = true)
    int atomicClaim(@Param("id") UUID id,
                    @Param("uid") UUID uid,
                    @Param("now") Instant now,
                    @Param("exp") Instant exp,
                    @Param("token") UUID token);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE assignment_submissions
            SET claim_expires_at = :exp
            WHERE id = :id
              AND status = 'CLAIMED'
              AND claimed_by = :uid
              AND lock_token = :token
              AND claim_expires_at > :now
            """, nativeQuery = true)
    int atomicExtendClaim(@Param("id") UUID id,
                          @Param("uid") UUID uid,
                          @Param("token") UUID token,
                          @Param("now") Instant now,
                          @Param("exp") Instant exp);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE assignment_submissions s
            SET status = CASE
                    WHEN EXISTS (SELECT 1 FROM assignment_grades g WHERE g.submission_id = s.id)
                    THEN 'PENDING_REGRADE'
                    ELSE 'SUBMITTED'
                END,
                claimed_by = NULL,
                claimed_at = NULL,
                claim_expires_at = NULL,
                lock_token = NULL,
                version = version + 1
            WHERE s.status = 'CLAIMED'
              AND s.claim_expires_at <= :now
            """, nativeQuery = true)
    int releaseExpiredClaims(@Param("now") Instant now);
}
