package com.venora.api.payment.domain;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentProofRepository extends JpaRepository<PaymentProof, UUID> {

	List<PaymentProof> findByAttemptIdIn(Collection<UUID> attemptIds);

}
