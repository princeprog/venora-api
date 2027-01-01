package com.venora.api.payment.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

public interface RefundRepository extends JpaRepository<Refund, UUID> {

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select r from Refund r where r.id = :id")
	Optional<Refund> lockById(UUID id);

	@Query("select coalesce(sum(r.amount), 0) from Refund r where r.reservationId = :reservationId and r.state = :state")
	long sumByReservationAndState(UUID reservationId, Refund.State state);

	@Query("""
			select r.reservationId as reservationId, sum(r.amount) as amount from Refund r
			where r.reservationId in :reservationIds and r.state = :state group by r.reservationId""")
	List<ReservationSum> sumByReservationsAndState(Collection<UUID> reservationIds, Refund.State state);

	@Query("select coalesce(sum(r.amount), 0) from Refund r where r.paymentId = :paymentId and r.state in :states")
	long sumByPaymentAndStates(UUID paymentId, Collection<Refund.State> states);

	@Query("select coalesce(sum(r.amount), 0) from Refund r where r.reservationId = :reservationId and r.state in :states")
	long sumByReservationAndStates(UUID reservationId, Collection<Refund.State> states);

	List<Refund> findByReservationIdOrderByCreatedAt(UUID reservationId);

	@Query("""
			select r from Refund r
			where r.businessId = :businessId and r.branchId in :branchIds and r.state in :states
			order by r.createdAt
			""")
	List<Refund> findByStates(UUID businessId, Collection<UUID> branchIds, Collection<Refund.State> states);

	List<Refund> findByShiftIdAndState(UUID shiftId, Refund.State state);

	List<Refund> findByPaymentIdInOrderByCreatedAt(Collection<UUID> paymentIds);

}
