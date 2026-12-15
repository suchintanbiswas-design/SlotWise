package com.slotwise.auth.repository;

import com.slotwise.auth.entity.RefreshToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.ZonedDateTime;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

    Optional<RefreshToken> findByTokenHash(String tokenHash);

    @Modifying(flushAutomatically = true)
    @Query("update RefreshToken rt set rt.revokedAt = :revokedAt where rt.user.id = :userId and rt.revokedAt is null")
    int revokeAllActiveByUserId(@Param("userId") UUID userId, @Param("revokedAt") ZonedDateTime revokedAt);

    @Modifying(flushAutomatically = true)
    @Query("update RefreshToken rt set rt.revokedAt = :revokedAt where rt.familyId = :familyId and rt.revokedAt is null")
    int revokeAllActiveByFamilyId(@Param("familyId") UUID familyId, @Param("revokedAt") ZonedDateTime revokedAt);
}
