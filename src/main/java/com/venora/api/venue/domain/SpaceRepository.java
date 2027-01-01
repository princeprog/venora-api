package com.venora.api.venue.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface SpaceRepository extends JpaRepository<Space, UUID> {

	List<Space> findByBusinessIdOrderByName(UUID businessId);

	List<Space> findByBranchIdOrderByName(UUID branchId);

	Optional<Space> findByIdAndBusinessId(UUID id, UUID businessId);

	List<Space> findByBusinessIdAndIdIn(UUID businessId, Collection<UUID> ids);

	@Query("select count(s) from Space s where s.businessId = :businessId and s.status <> 'archived'")
	long countCurrent(UUID businessId);

	boolean existsByBranchIdAndNameIgnoreCase(UUID branchId, String name);

}
