package com.venora.api.business.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface BranchRepository extends JpaRepository<Branch, UUID> {

	List<Branch> findByBusinessIdOrderByName(UUID businessId);

	Optional<Branch> findByIdAndBusinessId(UUID id, UUID businessId);

	List<Branch> findByBusinessIdAndIdIn(UUID businessId, Collection<UUID> ids);

	long countByBusinessIdAndActiveTrue(UUID businessId);

	boolean existsByBusinessIdAndNameIgnoreCase(UUID businessId, String name);

}
