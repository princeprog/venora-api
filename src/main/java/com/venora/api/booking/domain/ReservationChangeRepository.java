package com.venora.api.booking.domain;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ReservationChangeRepository extends JpaRepository<ReservationChange, UUID> {

	List<ReservationChange> findByReservationIdOrderByCreatedAt(UUID reservationId);

}
