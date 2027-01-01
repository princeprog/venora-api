package com.venora.api.platform.domain;

import java.time.Instant;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ActivityLogRepository extends JpaRepository<ActivityLog, UUID> {

	boolean existsByBusinessIdAndAction(UUID businessId, String action);

	@Query("""
			select a from ActivityLog a
			where a.businessId = :businessId
			  and (:subjectKind is null or a.subjectKind = :subjectKind)
			  and (:actorId is null or a.actorId = :actorId)
			  and a.occurredAt >= :from and a.occurredAt < :to
			order by a.occurredAt desc
			""")
	Page<ActivityLog> search(UUID businessId, String subjectKind, UUID actorId, Instant from, Instant to,
			Pageable pageable);

	@Query("select a from ActivityLog a where a.businessId is null order by a.occurredAt desc")
	Page<ActivityLog> platformEntries(Pageable pageable);

}
