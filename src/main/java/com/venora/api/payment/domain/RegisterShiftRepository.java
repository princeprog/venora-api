package com.venora.api.payment.domain;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

public interface RegisterShiftRepository extends JpaRepository<RegisterShift, UUID> {

	@Query("select s from RegisterShift s where s.branchId = :branchId and s.openedBy = :memberId and s.status = 'open'")
	Optional<RegisterShift> findOpen(UUID branchId, UUID memberId);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select s from RegisterShift s where s.id = :id")
	Optional<RegisterShift> lockById(UUID id);

	@Query("""
			select s from RegisterShift s
			where s.businessId = :businessId and s.branchId in :branchIds and s.openedAt >= :from and s.openedAt < :to
			order by s.openedAt desc
			""")
	List<RegisterShift> findInRange(UUID businessId, Collection<UUID> branchIds, Instant from, Instant to);

}
