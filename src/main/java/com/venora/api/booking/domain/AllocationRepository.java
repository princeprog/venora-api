package com.venora.api.booking.domain;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface AllocationRepository extends JpaRepository<Allocation, UUID> {

	/**
	 * Active allocations of these resources that overlap {@code [from, to)}. Holds past their deadline do not count:
	 * the next claim releases them.
	 */
	@Query("""
			select a from Allocation a
			where a.resourceId in :resourceIds and a.blocking = true and a.releasedAt is null
			  and a.startsAt < :to and a.endsAt > :from
			  and (a.reservationId is null or a.reservationId not in (
			      select r.id from Reservation r
			      where r.state = com.venora.api.booking.domain.Reservation.State.HELD and r.holdUntil <= :now))
			""")
	List<Allocation> findBusy(Collection<UUID> resourceIds, Instant from, Instant to, Instant now);

	/** Like {@link #findBusy}, ignoring one booking's own allocations (for moves and extensions). */
	@Query("""
			select a from Allocation a
			where a.resourceId in :resourceIds and a.blocking = true and a.releasedAt is null
			  and a.startsAt < :to and a.endsAt > :from
			  and (a.reservationId is null or a.reservationId <> :excluded)
			  and (a.reservationId is null or a.reservationId not in (
			      select r.id from Reservation r
			      where r.state = com.venora.api.booking.domain.Reservation.State.HELD and r.holdUntil <= :now))
			""")
	List<Allocation> findBusyExcluding(Collection<UUID> resourceIds, Instant from, Instant to, Instant now,
			UUID excluded);

	List<Allocation> findByReservationIdAndReleasedAtIsNull(UUID reservationId);

	List<Allocation> findByBlockIdAndReleasedAtIsNull(UUID blockId);

	List<Allocation> findByBlockIdInAndReleasedAtIsNull(Collection<UUID> blockIds);

	List<Allocation> findByOfferIdAndReleasedAtIsNull(UUID offerId);

	List<Allocation> findByOfferIdInAndReleasedAtIsNull(Collection<UUID> offerIds);

}
