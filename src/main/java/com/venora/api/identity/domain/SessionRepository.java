package com.venora.api.identity.domain;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface SessionRepository extends JpaRepository<Session, UUID> {

	Optional<Session> findByTokenDigest(String tokenDigest);

	@Modifying
	@Query("update Session s set s.revokedAt = :now where s.userId = :userId and s.revokedAt is null and s.id <> :keep")
	int revokeOthers(UUID userId, UUID keep, Instant now);

	@Modifying
	@Query("update Session s set s.revokedAt = :now where s.userId = :userId and s.revokedAt is null")
	int revokeAll(UUID userId, Instant now);

	@Modifying
	@Query("delete from Session s where s.expiresAt < :cutoff")
	int deleteExpiredBefore(Instant cutoff);

}
