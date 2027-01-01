package com.venora.api.venue.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ResourceRepository extends JpaRepository<Resource, UUID> {

	List<Resource> findByBranchIdOrderByName(UUID branchId);

	List<Resource> findByBusinessIdOrderByName(UUID businessId);

	Optional<Resource> findByIdAndBusinessId(UUID id, UUID businessId);

	List<Resource> findByBusinessIdAndIdIn(UUID businessId, Collection<UUID> ids);

	boolean existsByBranchIdAndNameIgnoreCase(UUID branchId, String name);

}
