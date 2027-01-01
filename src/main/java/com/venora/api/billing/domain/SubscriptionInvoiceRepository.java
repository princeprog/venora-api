package com.venora.api.billing.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

public interface SubscriptionInvoiceRepository extends JpaRepository<SubscriptionInvoice, UUID> {

	@Query("select coalesce(max(i.seq), 0) from SubscriptionInvoice i")
	long maxSeq();

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select i from SubscriptionInvoice i where i.id = :id")
	Optional<SubscriptionInvoice> lockById(UUID id);

	Optional<SubscriptionInvoice> findBySubscriptionIdAndState(UUID subscriptionId, SubscriptionInvoice.State state);

	boolean existsBySubscriptionIdAndState(UUID subscriptionId, SubscriptionInvoice.State state);

	List<SubscriptionInvoice> findByBusinessIdOrderByIssuedAtDesc(UUID businessId);

	List<SubscriptionInvoice> findByStateOrderByIssuedAtDesc(SubscriptionInvoice.State state, Limit limit);

	List<SubscriptionInvoice> findAllByOrderByIssuedAtDesc(Limit limit);

}
