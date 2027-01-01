package com.venora.api.booking.domain;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CheckInRepository extends JpaRepository<CheckIn, UUID> {

	Optional<CheckIn> findByReservationId(UUID reservationId);

}
