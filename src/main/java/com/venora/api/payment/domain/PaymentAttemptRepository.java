package com.venora.api.payment.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

public interface PaymentAttemptRepository extends JpaRepository<PaymentAttempt, UUID> {

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select a from PaymentAttempt a where a.id = :id")
	Optional<PaymentAttempt> lockById(UUID id);

	boolean existsByReservationIdAndState(UUID reservationId, PaymentAttempt.State state);

	boolean existsByReservationIdAndStateAndIdNot(UUID reservationId, PaymentAttempt.State state, UUID id);

	/** Whether this transfer reference was already used, ignoring rejected attempts. */
	@Query("""
			select count(a) > 0 from PaymentAttempt a
			where a.businessId = :businessId and a.method = :method and lower(a.reference) = lower(:reference)
			  and a.state <> com.venora.api.payment.domain.PaymentAttempt.State.REJECTED
			""")
	boolean referenceUsed(UUID businessId, PaymentMethod method, String reference);

	@Query("""
			select a from PaymentAttempt a
			where a.businessId = :businessId and a.branchId in :branchIds and a.state = :state
			order by a.submittedAt
			""")
	List<PaymentAttempt> findQueue(UUID businessId, Collection<UUID> branchIds, PaymentAttempt.State state);

	List<PaymentAttempt> findByReservationIdOrderBySubmittedAt(UUID reservationId);

}
