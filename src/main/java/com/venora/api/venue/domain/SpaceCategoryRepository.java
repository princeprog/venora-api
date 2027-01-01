package com.venora.api.venue.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SpaceCategoryRepository extends JpaRepository<SpaceCategory, UUID> {

	List<SpaceCategory> findByBusinessIdOrderByName(UUID businessId);

	Optional<SpaceCategory> findByIdAndBusinessId(UUID id, UUID businessId);

	Optional<SpaceCategory> findByBusinessIdAndNameIgnoreCase(UUID businessId, String name);

}
