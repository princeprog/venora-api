package com.venora.api.payment.domain;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ShiftTotalRepository extends JpaRepository<ShiftTotal, UUID> {

	List<ShiftTotal> findByShiftId(UUID shiftId);

}
