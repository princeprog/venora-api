package com.venora.api.billing.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

public interface SubscriptionPaymentRepository extends JpaRepository<SubscriptionPayment, UUID> {

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select p from SubscriptionPayment p where p.id = :id")
	Optional<SubscriptionPayment> lockById(UUID id);

	@Query("select coalesce(max(p.receiptSeq), 0) from SubscriptionPayment p")
	long maxReceiptSeq();

	@Query("""
			select coalesce(sum(p.amount), 0) from SubscriptionPayment p
			where p.invoiceId = :invoiceId and p.state = com.venora.api.billing.domain.SubscriptionPayment.State.APPROVED
			""")
	long approvedTotal(UUID invoiceId);

	@Query("""
			select count(p) > 0 from SubscriptionPayment p
			where p.method = :method and lower(p.reference) = lower(:reference)
			  and p.state <> com.venora.api.billing.domain.SubscriptionPayment.State.REJECTED
			""")
	boolean referenceUsed(String method, String reference);

	List<SubscriptionPayment> findByStateOrderBySubmittedAt(SubscriptionPayment.State state);

	List<SubscriptionPayment> findByInvoiceIdInOrderBySubmittedAt(Collection<UUID> invoiceIds);

}
