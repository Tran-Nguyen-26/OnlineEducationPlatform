package com.oep.coremodel.entity.course;

import com.oep.coremodel.entity.BaseEntity;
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
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "courses", indexes = {@Index(name = "idx_courses_lifecycle_status", columnList = "lifecycle_status"), @Index(name = "idx_courses_subject_id", columnList = "subject_id"), @Index(name = "idx_courses_created_by", columnList = "created_by")})
public class Course extends BaseEntity {
    @jakarta.persistence.Version
    @Column(name = "version", nullable = false)
    private Long version = 0L;


    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "subject_id", nullable = false)
    private Subject subject;

    @Column(name = "title", nullable = false, length = 255)
    private String title;

    @Column(name = "description", nullable = true, columnDefinition = "text")
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "lifecycle_status", nullable = false, length = 40)
    private CourseLifecycleStatus lifecycleStatus = CourseLifecycleStatus.DRAFT;

    @Column(name = "capacity", nullable = true)
    private Integer capacity;

    /** Null means this course has no tuition fee tracked (free / not applicable). */
    @Column(name = "fee_amount", nullable = true, precision = 12, scale = 2)
    private BigDecimal feeAmount;

    @Column(name = "start_at", nullable = true)
    private Instant startAt;

    @Column(name = "end_at", nullable = true)
    private Instant endAt;

    @Column(name = "access_period_days", nullable = true)
    private Integer accessPeriodDays;

    /** Share of the final grade coming from quizzes (assignments get the remainder). */
    @Column(name = "quiz_weight_percent", nullable = false, columnDefinition = "integer not null default 50")
    private int quizWeightPercent = 50;

    /** Minimum final percentage (0-100) required to pass / earn the certificate; null is read as {@link #DEFAULT_PASSING_PERCENT} (BRD v1.3: 70%). */
    @Column(name = "passing_percent", nullable = true)
    private Integer passingPercent;

    public static final int DEFAULT_PASSING_PERCENT = 70;

    /** A course always has a pass threshold: an unset value means the default instead of "everyone passes". */
    public Integer getPassingPercent() {
        return passingPercent != null ? passingPercent : DEFAULT_PASSING_PERCENT;
    }

    @Enumerated(EnumType.STRING)
    @Column(name = "learning_mode", nullable = false, length = 40)
    private LearningMode learningMode = LearningMode.SEQUENTIAL;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by", nullable = false)
    private User createdBy;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** UPCOMING until startAt, ENDED after endAt, otherwise ONGOING (missing dates never restrict). */
    public com.oep.coremodel.enums.CoursePhase currentPhase() {
        Instant now = Instant.now();
        if (startAt != null && now.isBefore(startAt)) return com.oep.coremodel.enums.CoursePhase.UPCOMING;
        if (endAt != null && now.isAfter(endAt)) return com.oep.coremodel.enums.CoursePhase.ENDED;
        return com.oep.coremodel.enums.CoursePhase.ONGOING;
    }

    /** Returns min(endAt, activeAt + accessPeriodDays) if both non-null, else whichever is non-null. */
    public Instant computeAccessExpiresAt(Instant activeAt) {
        Instant periodExpiry = (activeAt != null && accessPeriodDays != null)
                ? activeAt.plus(accessPeriodDays, ChronoUnit.DAYS)
                : null;
        if (endAt != null && periodExpiry != null) {
            return endAt.isBefore(periodExpiry) ? endAt : periodExpiry;
        }
        return endAt != null ? endAt : periodExpiry;
    }
}
