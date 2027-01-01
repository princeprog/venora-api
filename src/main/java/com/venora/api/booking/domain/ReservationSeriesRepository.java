package com.venora.api.booking.domain;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

public interface ReservationSeriesRepository extends JpaRepository<ReservationSeries, UUID> {

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select s from ReservationSeries s where s.id = :id and s.businessId = :businessId")
	Optional<ReservationSeries> lockByIdAndBusinessId(UUID id, UUID businessId);

	Optional<ReservationSeries> findByIdAndBusinessId(UUID id, UUID businessId);

}
