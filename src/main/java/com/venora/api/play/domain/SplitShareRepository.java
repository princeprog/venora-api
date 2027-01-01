package com.venora.api.play.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

public interface SplitShareRepository extends JpaRepository<SplitShare, UUID> {

	Optional<SplitShare> findByTokenDigest(String tokenDigest);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select s from SplitShare s where s.tokenDigest = :digest")
	Optional<SplitShare> lockByTokenDigest(String digest);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select s from SplitShare s where s.id = :id")
	Optional<SplitShare> lockById(UUID id);

	List<SplitShare> findByReservationIdOrderByCreatedAt(UUID reservationId);

	List<SplitShare> findByReservationIdAndStateIn(UUID reservationId, Collection<SplitShare.State> states);

	List<SplitShare> findByParticipantIdInOrderByCreatedAt(Collection<UUID> participantIds);

}
