package com.venora.api.customer.domain;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface VoucherRedemptionRepository extends JpaRepository<VoucherRedemption, UUID> {

	@Query("select count(r) from VoucherRedemption r where r.voucherId = :voucherId and r.state <> com.venora.api.customer.domain.VoucherRedemption.State.RELEASED")
	long countCounting(UUID voucherId);

	@Query("select count(r) from VoucherRedemption r where r.voucherId = :voucherId and r.customerId in :customerIds and r.state <> com.venora.api.customer.domain.VoucherRedemption.State.RELEASED")
	long countCountingFor(UUID voucherId, Collection<UUID> customerIds);

	List<VoucherRedemption> findByReservationId(UUID reservationId);

	List<VoucherRedemption> findByVoucherIdOrderByCreatedAtDesc(UUID voucherId);

}
