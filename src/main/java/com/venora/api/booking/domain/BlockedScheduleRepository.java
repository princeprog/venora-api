package com.venora.api.booking.domain;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface BlockedScheduleRepository extends JpaRepository<BlockedSchedule, UUID> {

	Optional<BlockedSchedule> findByIdAndBusinessId(UUID id, UUID businessId);

	@Query("""
			select b from BlockedSchedule b
			where b.businessId = :businessId and b.branchId in :branchIds
			  and b.startsAt < :to and b.endsAt > :from
			order by b.startsAt
			""")
	List<BlockedSchedule> findInRange(UUID businessId, Collection<UUID> branchIds, Instant from, Instant to);

}
