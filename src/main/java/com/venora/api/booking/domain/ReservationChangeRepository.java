package com.venora.api.booking.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ReservationChangeRepository extends JpaRepository<ReservationChange, UUID> {

	List<ReservationChange> findByReservationIdOrderByCreatedAt(UUID reservationId);

	Optional<ReservationChange> findFirstByReservationIdAndState(UUID reservationId, String state);

	Optional<ReservationChange> findByIdAndBusinessId(UUID id, UUID businessId);

	/** Open guest requests at these branches, oldest first. */
	@Query("""
			select c from ReservationChange c, Reservation r
			where r.id = c.reservationId and c.businessId = :businessId and r.branchId = :branchId
			  and c.state = 'proposed'
			order by c.createdAt
			""")
	List<ReservationChange> findProposed(UUID businessId, UUID branchId);

}
