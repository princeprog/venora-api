package com.venora.api.identity.domain;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface PasswordResetRepository extends JpaRepository<PasswordReset, UUID> {

	Optional<PasswordReset> findByTokenDigest(String tokenDigest);

	@Query("select r from PasswordReset r where r.userId = :userId and r.usedAt is null and r.revokedAt is null")
	Optional<PasswordReset> findOpen(UUID userId);

}
