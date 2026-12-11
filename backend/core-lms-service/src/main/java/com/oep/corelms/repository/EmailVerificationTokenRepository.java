package com.oep.corelms.repository;

import com.oep.coremodel.entity.identity.EmailVerificationToken;
import com.oep.coremodel.enums.VerificationPurpose;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface EmailVerificationTokenRepository extends JpaRepository<EmailVerificationToken, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from EmailVerificationToken t join fetch t.user where t.tokenHash = :hash")
    Optional<EmailVerificationToken> findByTokenHashForUpdate(@Param("hash") String hash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from EmailVerificationToken t join fetch t.user " +
           "where t.user.id = :userId and t.purpose = :purpose and t.usedAt is null " +
           "order by t.createdAt desc")
    java.util.List<EmailVerificationToken> findActiveByUserAndPurposeForUpdate(
            @Param("userId") UUID userId, @Param("purpose") VerificationPurpose purpose);

    @Modifying
    @Query("update EmailVerificationToken t set t.usedAt = :now " +
           "where t.user.id = :userId and t.purpose = :purpose and t.usedAt is null")
    int invalidateUnused(@Param("userId") UUID userId,
                         @Param("purpose") VerificationPurpose purpose,
                         @Param("now") Instant now);

    @Modifying
    @Query("delete from EmailVerificationToken t where t.user.id = :userId")
    int deleteAllByUserId(@Param("userId") UUID userId);
}
