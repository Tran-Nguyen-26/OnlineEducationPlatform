package com.oep.coremodel.entity.identity;

import com.oep.coremodel.entity.BaseEntity;
import com.oep.coremodel.enums.PrivacyRequestStatus;
import com.oep.coremodel.enums.PrivacyRequestType;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

@Getter
@Setter
@Entity
@Table(name = "account_privacy_requests", indexes = {
        @Index(name = "idx_apr_status_requested", columnList = "status, requested_at"),
        @Index(name = "idx_apr_user_id", columnList = "user_id, requested_at")
})
public class AccountPrivacyRequest extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(name = "request_type", nullable = false, length = 20)
    private PrivacyRequestType requestType;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private PrivacyRequestStatus status = PrivacyRequestStatus.PENDING;

    @Column(name = "reason", columnDefinition = "text")
    private String reason;

    @Column(name = "requested_at", nullable = false)
    private Instant requestedAt = Instant.now();

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "processed_by")
    private User processedBy;

    @Column(name = "processed_at")
    private Instant processedAt;

    @Column(name = "admin_note", columnDefinition = "text")
    private String adminNote;

    @Version
    @Column(name = "version", nullable = false)
    private long version = 0L;
}
