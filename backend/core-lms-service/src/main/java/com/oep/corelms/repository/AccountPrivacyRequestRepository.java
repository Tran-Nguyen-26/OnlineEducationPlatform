package com.oep.corelms.repository;

import com.oep.coremodel.entity.identity.AccountPrivacyRequest;
import com.oep.coremodel.enums.PrivacyRequestStatus;
import com.oep.coremodel.enums.PrivacyRequestType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface AccountPrivacyRequestRepository extends JpaRepository<AccountPrivacyRequest, UUID> {

    List<AccountPrivacyRequest> findByUser_IdOrderByRequestedAtDesc(UUID userId);

    boolean existsByUser_IdAndRequestTypeAndStatus(UUID userId, PrivacyRequestType requestType, PrivacyRequestStatus status);

    @Query("select r from AccountPrivacyRequest r join fetch r.user where (:status is null or r.status = :status) order by r.requestedAt desc")
    Page<AccountPrivacyRequest> findAllForAdmin(@Param("status") PrivacyRequestStatus status, Pageable pageable);
}
