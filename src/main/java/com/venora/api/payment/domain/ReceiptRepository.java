package com.venora.api.payment.domain;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ReceiptRepository extends JpaRepository<Receipt, UUID> {

	Optional<Receipt> findByPaymentId(UUID paymentId);

}
