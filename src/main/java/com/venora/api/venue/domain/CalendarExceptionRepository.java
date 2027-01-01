package com.venora.api.venue.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface CalendarExceptionRepository extends JpaRepository<CalendarException, UUID> {

	@Query("""
			select e from CalendarException e
			where e.branchId = :branchId and e.active = true and e.localDate between :from and :to
			order by e.localDate
			""")
	List<CalendarException> findActive(UUID branchId, LocalDate from, LocalDate to);

	Optional<CalendarException> findByIdAndBusinessId(UUID id, UUID businessId);

}
