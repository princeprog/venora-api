package com.venora.api.payment.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

public interface PaymentRepository extends JpaRepository<Payment, UUID> {

	@Query("select coalesce(sum(p.amount), 0) from Payment p where p.reservationId = :reservationId")
	long sumByReservation(UUID reservationId);

	@Query("""
			select p.reservationId as reservationId, sum(p.amount) as amount from Payment p
			where p.reservationId in :reservationIds group by p.reservationId""")
	List<ReservationSum> sumByReservations(Collection<UUID> reservationIds);

	@Query("select coalesce(max(p.receiptSeq), 0) from Payment p where p.businessId = :businessId")
	long maxReceiptSeq(UUID businessId);

	List<Payment> findByReservationIdOrderByReceivedAt(UUID reservationId);

	Optional<Payment> findByAttemptId(UUID attemptId);

	List<Payment> findByShiftId(UUID shiftId);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select p from Payment p where p.id = :id")
	Optional<Payment> lockById(UUID id);

}
