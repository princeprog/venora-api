package com.venora.api.customer.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface VoucherRepository extends JpaRepository<Voucher, UUID> {

	Optional<Voucher> findByBusinessIdAndCode(UUID businessId, String code);

	Optional<Voucher> findByIdAndBusinessId(UUID id, UUID businessId);

	List<Voucher> findByBusinessIdOrderByCreatedAtDesc(UUID businessId);

}
