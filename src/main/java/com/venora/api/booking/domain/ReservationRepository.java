package com.venora.api.booking.domain;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

public interface ReservationRepository extends JpaRepository<Reservation, UUID> {

	Optional<Reservation> findByIdAndBusinessId(UUID id, UUID businessId);

	boolean existsByReference(String reference);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select r from Reservation r where r.id = :id")
	Optional<Reservation> lockById(UUID id);

	/** Holds past their deadline, locked and skipped if another worker has them. */
	@Query(value = """
			select * from booking.reservations
			where state = 'held' and hold_until <= :now
			order by hold_until limit :limit
			for update skip locked
			""", nativeQuery = true)
	List<Reservation> lockDueHolds(Instant now, int limit);

	/** Lapsed holds that still occupy any of these resources in the range. */
	@Query(value = """
			select r.* from booking.reservations r
			where r.state = 'held' and r.hold_until <= :now
			  and exists (select 1 from booking.allocations a
			              where a.reservation_id = r.id and a.resource_id in (:resourceIds)
			                and a.released_at is null and a.starts_at < :to and a.ends_at > :from)
			for update
			""", nativeQuery = true)
	List<Reservation> lockLapsedHolds(Collection<UUID> resourceIds, Instant from, Instant to, Instant now);

	@Query("""
			select r from Reservation r
			where r.businessId = :businessId and r.branchId in :branchIds
			  and r.startsAt < :to and r.endsAt > :from
			order by r.startsAt
			""")
	List<Reservation> findInRange(UUID businessId, Collection<UUID> branchIds, Instant from, Instant to);

	List<Reservation> findByIdIn(Collection<UUID> ids);

	List<Reservation> findBySeriesIdOrderByStartsAt(UUID seriesId);

	/**
	 * Confirmed bookings that start within the window and were made before it opened, still without a reminder.
	 * Locked and skipped if another worker has them.
	 */
	@Query(value = """
			select * from booking.reservations
			where state = 'confirmed' and reminded_at is null and starts_at > :now and starts_at <= :until
			  and checked_terms_at <= starts_at - make_interval(hours => :aheadHours)
			order by starts_at
			limit 100
			for update skip locked
			""", nativeQuery = true)
	List<Reservation> lockDueReminders(Instant now, Instant until, int aheadHours);

	Optional<Reservation> findByReference(String reference);

	Optional<Reservation> findByBusinessIdAndReference(UUID businessId, String reference);

	/** Reviews waiting past their due time that nobody has raised yet. */
	@Query(value = """
			select * from booking.reservations
			where state = 'under_review' and review_due <= :now and review_escalated_at is null
			order by review_due limit 100
			for update skip locked
			""", nativeQuery = true)
	List<Reservation> lockOverdueReviews(Instant now);

	/** Reviews whose booking time has arrived. */
	@Query(value = """
			select * from booking.reservations
			where state = 'under_review' and starts_at <= :now
			order by starts_at limit 100
			for update skip locked
			""", nativeQuery = true)
	List<Reservation> lockStartedReviews(Instant now);

	@Query("""
			select r from Reservation r
			where r.businessId = :businessId and r.branchId = :branchId and r.state in :states
			  and r.startsAt < :to and r.endsAt > :from
			order by r.startsAt
			""")
	List<Reservation> findByStates(UUID businessId, UUID branchId, Collection<Reservation.State> states, Instant from,
			Instant to);

}
