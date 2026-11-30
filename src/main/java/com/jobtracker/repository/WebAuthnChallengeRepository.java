package com.jobtracker.repository;

import com.jobtracker.entity.WebAuthnChallenge;
import com.jobtracker.entity.enums.WebAuthnChallengeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

public interface WebAuthnChallengeRepository extends JpaRepository<WebAuthnChallenge, UUID> {
    Optional<WebAuthnChallenge> findByIdAndTypeAndUsedFalse(UUID id, WebAuthnChallengeType type);
    @Modifying
    @Query("DELETE FROM WebAuthnChallenge c WHERE c.expiresAt < :threshold")
    int deleteExpiredBefore(@Param("threshold") LocalDateTime threshold);
}
