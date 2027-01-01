package com.venora.api.customer.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface CustomerRepository extends JpaRepository<Customer, UUID> {

	@Query("select c from Customer c where c.businessId = :businessId and lower(c.email) = lower(:email) and c.mergedIntoId is null")
	Optional<Customer> findActiveByEmail(UUID businessId, String email);

	@Query("select c from Customer c where c.businessId = :businessId and c.phone = :phone and c.mergedIntoId is null")
	Optional<Customer> findActiveByPhone(UUID businessId, String phone);

	Optional<Customer> findByIdAndBusinessId(UUID id, UUID businessId);

	List<Customer> findByBusinessIdAndIdIn(UUID businessId, Collection<UUID> ids);

	List<Customer> findByBusinessIdAndMergedIntoId(UUID businessId, UUID mergedIntoId);

	@Query("select c from Customer c where c.businessId = :businessId and c.id = :id")
	@org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
	Optional<Customer> lockByIdAndBusinessId(UUID id, UUID businessId);

}
