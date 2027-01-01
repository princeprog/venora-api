package com.venora.api.billing.domain;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface BillingProofRepository extends JpaRepository<BillingProof, UUID> {

	List<BillingProof> findBySubscriptionPaymentIdIn(Collection<UUID> paymentIds);

}
