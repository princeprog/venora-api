package com.venora.api.play.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

public interface GameRepository extends JpaRepository<Game, UUID> {

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select g from Game g where g.id = :id")
	Optional<Game> lockById(UUID id);

	@Query("select g from Game g where g.reservationId = :reservationId and g.state <> com.venora.api.play.domain.Game.State.CANCELED")
	Optional<Game> findLive(UUID reservationId);

	List<Game> findByStateOrderByPublishedAtDesc(Game.State state);

	List<Game> findByOrganizerIdOrderByCreatedAtDesc(UUID organizerId);

	List<Game> findByIdIn(Collection<UUID> ids);

}
