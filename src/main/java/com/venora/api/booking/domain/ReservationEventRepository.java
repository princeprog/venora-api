package com.venora.api.booking.domain;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ReservationEventRepository extends JpaRepository<ReservationEvent, UUID> {

	List<ReservationEvent> findByReservationIdOrderByEventTime(UUID reservationId);

}
