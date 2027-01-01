package com.venora.api.booking.domain;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

public interface ContactCheckRepository extends JpaRepository<ContactCheck, UUID> {

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select c from ContactCheck c where c.id = :id")
	Optional<ContactCheck> lockById(UUID id);

}
