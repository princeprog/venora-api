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

public interface WaitlistOfferRepository extends JpaRepository<WaitlistOffer, UUID> {

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select o from WaitlistOffer o where o.tokenDigest = :tokenDigest")
	Optional<WaitlistOffer> lockByTokenDigest(String tokenDigest);

	Optional<WaitlistOffer> findByTokenDigest(String tokenDigest);

	/** The live offer of an entry, if any. */
	@Query("""
			select o from WaitlistOffer o
			where o.entryId = :entryId and o.state = com.venora.api.booking.domain.WaitlistOffer.State.OFFERED
			""")
	Optional<WaitlistOffer> findLive(UUID entryId);

	List<WaitlistOffer> findByEntryIdOrderByOfferedAt(UUID entryId);

	List<WaitlistOffer> findByEntryIdIn(Collection<UUID> entryIds);

	/** Offers past their deadline, locked and skipped if another worker has them. */
	@Query(value = """
			select * from booking.waitlist_offers
			where state = 'offered' and expires_at <= :now
			order by expires_at
			limit :limit
			for update skip locked
			""", nativeQuery = true)
	List<WaitlistOffer> lockDue(Instant now, int limit);

	/** Live offers whose allocations touch these resources in {@code [from, to)}, for the calendar. */
	@Query("""
			select distinct o from WaitlistOffer o, Allocation a
			where a.offerId = o.id and a.releasedAt is null and a.resourceId in :resourceIds
			  and a.startsAt < :to and a.endsAt > :from
			  and o.state = com.venora.api.booking.domain.WaitlistOffer.State.OFFERED
			""")
	List<WaitlistOffer> findLiveOn(Collection<UUID> resourceIds, Instant from, Instant to);

}
