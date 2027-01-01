package com.venora.api.payment.domain;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface AdjustmentRepository extends JpaRepository<Adjustment, UUID> {

	@Query("select coalesce(sum(a.amount), 0) from Adjustment a where a.reservationId = :reservationId")
	long sumByReservation(UUID reservationId);

	@Query("""
			select a.reservationId as reservationId, sum(a.amount) as amount from Adjustment a
			where a.reservationId in :reservationIds group by a.reservationId""")
	List<ReservationSum> sumByReservations(Collection<UUID> reservationIds);

	List<Adjustment> findByReservationIdOrderByPostedAt(UUID reservationId);

}
