package com.venora.api.booking.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface BookingLinkRepository extends JpaRepository<BookingLink, UUID> {

	Optional<BookingLink> findByTokenDigest(String tokenDigest);

	List<BookingLink> findByReservationId(UUID reservationId);

}
