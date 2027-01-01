package com.venora.api.play.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

public interface GameParticipantRepository extends JpaRepository<GameParticipant, UUID> {

	Optional<GameParticipant> findByGameIdAndPlayerId(UUID gameId, UUID playerId);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select p from GameParticipant p where p.id = :id")
	Optional<GameParticipant> lockById(UUID id);

	List<GameParticipant> findByGameIdOrderByRequestedAt(UUID gameId);

	List<GameParticipant> findByGameIdAndStateInOrderByRequestedAt(UUID gameId, Collection<GameParticipant.State> states);

	long countByGameIdAndStateIn(UUID gameId, Collection<GameParticipant.State> states);

	List<GameParticipant> findByPlayerIdOrderByRequestedAtDesc(UUID playerId);

	/** The game an offer belongs to, read without loading either row, so a later lock sees fresh state. */
	@Query("select p.gameId from GameParticipant p, PlayerOffer o where o.participantId = p.id and o.id = :offerId")
	Optional<UUID> findGameIdByOfferId(UUID offerId);

	@Query("select p.gameId as gameId, count(p) as places from GameParticipant p where p.gameId in :gameIds "
			+ "and p.state in :states group by p.gameId")
	List<PlaceCount> countPlaces(Collection<UUID> gameIds, Collection<GameParticipant.State> states);

	interface PlaceCount {

		UUID getGameId();

		long getPlaces();

	}

}
