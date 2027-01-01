package com.venora.api.play.domain;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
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

	/**
	 * Open games starting within [from, to), soonest first; {@code sport} is lower case, or empty for every sport.
	 */
	@Query("""
			select g from Game g
			where g.state = com.venora.api.play.domain.Game.State.OPEN
			  and g.startsAt >= :from and g.startsAt < :to
			  and (:sport = '' or lower(g.sport) = :sport)
			order by g.startsAt, g.id
			""")
	List<Game> findOpen(Instant from, Instant to, String sport, Limit limit);

	List<Game> findByOrganizerIdOrderByCreatedAtDesc(UUID organizerId);

	List<Game> findByIdIn(Collection<UUID> ids);

}
