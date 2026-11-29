package com.oep.coremodel.entity.assignment;

import com.oep.coremodel.entity.BaseEntity;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.identity.User;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;
import com.oep.coremodel.enums.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(
        name = "assignment_submissions",
        uniqueConstraints = {@UniqueConstraint(name = "uq_assignment_submissions_assignment_id_enrollment_id", columnNames = {"assignment_id", "enrollment_id"})},
        indexes = {
                @Index(name = "idx_assignment_submissions_assignment_id_submitted_at", columnList = "assignment_id, submitted_at"),
                @Index(name = "idx_assignment_submissions_status_claim_expires", columnList = "status, claim_expires_at")
        }
)
public class AssignmentSubmission extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "assignment_id", nullable = false)
    private Assignment assignment;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "enrollment_id", nullable = false)
    private Enrollment enrollment;

    @Column(name = "text_content", nullable = true, columnDefinition = "text")
    private String textContent;

    @Column(name = "submission_count", nullable = false)
    private int submissionCount = 1;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 40)
    private AssignmentStatus status = AssignmentStatus.SUBMITTED;

    @Column(name = "submitted_at", nullable = false)
    private Instant submittedAt = Instant.now();

    @Column(name = "is_late", nullable = false)
    private boolean late = false;

    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "claimed_by", nullable = true)
    private User claimedBy;

    @Column(name = "claimed_at", nullable = true)
    private Instant claimedAt;

    @Column(name = "claim_expires_at", nullable = true)
    private Instant claimExpiresAt;

    @Column(name = "lock_token", nullable = true)
    private UUID lockToken;

    /** Optimistic lock: two instructors grading the same submission at once no longer overwrite each other silently. */
    @jakarta.persistence.Version
    @Column(name = "version", nullable = false)
    private long version;

    public boolean isClaimActive(Instant now) {
        return status == AssignmentStatus.CLAIMED && claimExpiresAt != null && claimExpiresAt.isAfter(now);
    }
}
