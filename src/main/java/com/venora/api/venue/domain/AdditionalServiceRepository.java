package com.venora.api.venue.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AdditionalServiceRepository extends JpaRepository<AdditionalService, UUID> {

	List<AdditionalService> findByBranchIdOrderByName(UUID branchId);

	Optional<AdditionalService> findByIdAndBusinessId(UUID id, UUID businessId);

	List<AdditionalService> findByBusinessIdAndIdIn(UUID businessId, Collection<UUID> ids);

	boolean existsByBranchIdAndNameIgnoreCase(UUID branchId, String name);

}
