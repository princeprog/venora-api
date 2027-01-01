package com.venora.api.venue.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SpaceImageRepository extends JpaRepository<SpaceImage, UUID> {

	List<SpaceImage> findBySpaceIdOrderBySortOrder(UUID spaceId);

	List<SpaceImage> findBySpaceIdInOrderBySortOrder(Collection<UUID> spaceIds);

	Optional<SpaceImage> findByIdAndBusinessId(UUID id, UUID businessId);

	long countBySpaceId(UUID spaceId);

}
