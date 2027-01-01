package com.venora.api.venue.domain;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AmenityRepository extends JpaRepository<Amenity, UUID> {

	List<Amenity> findByBusinessIdOrderByName(UUID businessId);

	List<Amenity> findByBusinessIdAndIdIn(UUID businessId, Collection<UUID> ids);

	boolean existsByBusinessIdAndNameIgnoreCase(UUID businessId, String name);

}
