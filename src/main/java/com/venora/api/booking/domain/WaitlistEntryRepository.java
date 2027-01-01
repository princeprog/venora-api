package com.venora.api.booking.domain;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

public interface WaitlistEntryRepository extends JpaRepository<WaitlistEntry, UUID> {

	Optional<WaitlistEntry> findByTokenDigest(String tokenDigest);

	Optional<WaitlistEntry> findByIdAndBusinessId(UUID id, UUID businessId);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select e from WaitlistEntry e where e.id = :id")
	Optional<WaitlistEntry> lockById(UUID id);

	@Query("""
			select count(e) > 0 from WaitlistEntry e
			where e.spaceId = :spaceId and e.customerId = :customerId and e.startsAt = :startsAt
			  and e.endsAt = :endsAt
			  and e.state in (com.venora.api.booking.domain.WaitlistEntry.State.WAITING,
			                  com.venora.api.booking.domain.WaitlistEntry.State.OFFERED)
			""")
	boolean existsOpen(UUID spaceId, UUID customerId, Instant startsAt, Instant endsAt);

	/** Waiting requests in queue order, locked and skipped if another worker is matching them. */
	@Query(value = """
			select * from booking.waitlist_entries
			where branch_id = :branchId and state = 'waiting'
			order by queued_at, id
			limit :limit
			for update skip locked
			""", nativeQuery = true)
	List<WaitlistEntry> lockWaiting(UUID branchId, int limit);

	/** Closes waiting requests whose time has started without opening up. */
	@Modifying
	@Query(value = """
			update booking.waitlist_entries
			set state = 'lapsed', closed_at = :now, close_reason = 'The time passed before it opened', updated_at = :now
			where state = 'waiting' and starts_at <= :now
			""", nativeQuery = true)
	int lapsePassed(Instant now);

	/** Branches with someone waiting for a time that has not started. */
	@Query("""
			select distinct e.branchId from WaitlistEntry e
			where e.state = com.venora.api.booking.domain.WaitlistEntry.State.WAITING and e.startsAt > :now
			""")
	List<UUID> branchesWithWaiting(Instant now);

	/** Queue position: open requests for an overlapping time on the same space, queued earlier. */
	@Query("""
			select count(e) from WaitlistEntry e
			where e.spaceId = :spaceId and e.startsAt < :endsAt and e.endsAt > :startsAt
			  and e.queuedAt < :queuedAt
			  and e.state in (com.venora.api.booking.domain.WaitlistEntry.State.WAITING,
			                  com.venora.api.booking.domain.WaitlistEntry.State.OFFERED)
			""")
	long countAhead(UUID spaceId, Instant startsAt, Instant endsAt, Instant queuedAt);

	@Query("""
			select e from WaitlistEntry e
			where e.businessId = :businessId and e.branchId in :branchIds and e.state in :states
			  and e.startsAt < :to and e.endsAt > :from
			order by e.startsAt, e.queuedAt
			""")
	List<WaitlistEntry> findForStaff(UUID businessId, Collection<UUID> branchIds,
			Collection<WaitlistEntry.State> states, Instant from, Instant to);

}
