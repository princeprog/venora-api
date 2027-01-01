package com.venora.api.billing.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface SubscriptionRepository extends JpaRepository<Subscription, UUID> {

	@Query("select s from Subscription s where s.businessId = :businessId and s.closedAt is null")
	Optional<Subscription> findOpen(UUID businessId);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select s from Subscription s where s.businessId = :businessId and s.closedAt is null")
	Optional<Subscription> lockOpen(UUID businessId);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select s from Subscription s where s.id = :id")
	Optional<Subscription> lockById(UUID id);

	boolean existsByBusinessId(UUID businessId);

	@Query("select s from Subscription s where s.closedAt is null")
	List<Subscription> findAllOpen();

}
