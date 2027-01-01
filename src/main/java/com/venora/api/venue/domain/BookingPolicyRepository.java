package com.venora.api.venue.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface BookingPolicyRepository extends JpaRepository<BookingPolicy, UUID> {

	List<BookingPolicy> findBySpaceIdOrderByVersionDesc(UUID spaceId);

	@Query("""
			select p from BookingPolicy p
			where p.spaceId = :spaceId and p.startDate <= :date
			order by p.version desc limit 1
			""")
	Optional<BookingPolicy> findEffective(UUID spaceId, LocalDate date);

	@Query("select coalesce(max(p.version), 0) from BookingPolicy p where p.spaceId = :spaceId")
	int maxVersion(UUID spaceId);

}
