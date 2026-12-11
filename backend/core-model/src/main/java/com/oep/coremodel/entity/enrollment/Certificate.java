package com.oep.coremodel.entity.enrollment;

import com.oep.coremodel.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;

/** Auto-issued the moment an Admin marks an enrollment COMPLETED (see AdminEnrollmentService); never hard-deleted. */
@Getter
@Setter
@Entity
@Table(name = "certificates")
public class Certificate extends BaseEntity {

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "enrollment_id", nullable = false, unique = true)
    private Enrollment enrollment;

    @Column(name = "certificate_number", nullable = false, length = 40, unique = true)
    private String certificateNumber;

    @CreationTimestamp
    @Column(name = "issued_at", nullable = false, updatable = false)
    private Instant issuedAt;

    @Column(name = "final_percent", nullable = true, precision = 5, scale = 2)
    private BigDecimal finalPercent;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "open_badge_json", nullable = true, columnDefinition = "jsonb")
    private String openBadgeJson;

    @Column(name = "open_badge_jwt", nullable = true, columnDefinition = "text")
    private String openBadgeJwt;

    @Column(name = "badge_kid", nullable = true, length = 128)
    private String badgeKid;

    @Column(name = "revoked_at", nullable = true)
    private Instant revokedAt;

    @Column(name = "revocation_reason", nullable = true, length = 500)
    private String revocationReason;
}
