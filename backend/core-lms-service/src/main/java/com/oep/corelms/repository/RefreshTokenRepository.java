package com.oep.corelms.repository;

import com.oep.coremodel.entity.identity.RefreshToken;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {
    Optional<RefreshToken> findByTokenHash(String tokenHash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from RefreshToken r where r.tokenHash = :hash")
    Optional<RefreshToken> findByTokenHashForUpdate(@Param("hash") String hash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from RefreshToken r where r.user.id = :userId and r.revoked = false and r.expiresAt > :now order by r.lastUsedAt asc")
    List<RefreshToken> findActiveForUpdate(@Param("userId") UUID userId, @Param("now") Instant now);

    List<RefreshToken> findByUser_IdAndRevokedFalseAndExpiresAtAfterOrderByLastUsedAtDesc(UUID userId, Instant now);

    Optional<RefreshToken> findByIdAndUser_Id(UUID id, UUID userId);

    List<RefreshToken> findByUser_IdAndRevokedFalse(UUID userId);

    @Modifying
    @Query("update RefreshToken r set r.revoked = true where r.user.id = :userId and r.revoked = false")
    int revokeAllForUser(@Param("userId") UUID userId);
}
