package com.oep.coremodel.entity.registration;

import com.oep.coremodel.entity.BaseEntity;
import com.oep.coremodel.entity.course.Course;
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
@Table(name = "course_invite_codes")
public class CourseInviteCode extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "course_id", nullable = false)
    private Course course;

    @Column(name = "code", nullable = false, length = 100, unique = true)
    private String code;

    @Column(name = "expires_at", nullable = true)
    private Instant expiresAt;

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    /** Null = unlimited (class/cohort code). Otherwise the code stops working after this many successful enrollments. */
    @Column(name = "max_uses", nullable = true)
    private Integer maxUses;

    @Column(name = "used_count", nullable = false)
    private int usedCount = 0;

    @Enumerated(EnumType.STRING)
    @Column(name = "code_type", nullable = false, length = 20)
    private InviteCodeType codeType = InviteCodeType.ENROLLMENT;

    @Column(name = "extension_days", nullable = true)
    private Integer extensionDays;

    @Column(name = "batch_id", nullable = true)
    private UUID batchId;

    @Column(name = "revoked_at", nullable = true)
    private Instant revokedAt;

    @Column(name = "revoked_reason", nullable = true, length = 255)
    private String revokedReason;

    @Column(name = "reissued_from_id", nullable = true)
    private UUID reissuedFromId;

    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "created_by", nullable = true)
    private User createdBy;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}
