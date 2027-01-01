package com.venora.api.play.domain;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

public interface PlayerOfferRepository extends JpaRepository<PlayerOffer, UUID> {

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select o from PlayerOffer o where o.id = :id")
	Optional<PlayerOffer> lockById(UUID id);

	@Query("select o from PlayerOffer o where o.participantId = :participantId and o.state = com.venora.api.play.domain.PlayerOffer.State.LIVE")
	Optional<PlayerOffer> findLive(UUID participantId);

	@Query("select o from PlayerOffer o where o.participantId in :participantIds and o.state = com.venora.api.play.domain.PlayerOffer.State.LIVE")
	List<PlayerOffer> findLive(Collection<UUID> participantIds);

	@Query("select o.id from PlayerOffer o where o.state = com.venora.api.play.domain.PlayerOffer.State.LIVE and o.expiresAt <= :now order by o.expiresAt")
	List<UUID> findDue(Instant now);

}
