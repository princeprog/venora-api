package com.venora.api.venue.domain;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface SpaceResourceRepository extends JpaRepository<SpaceResource, UUID> {

	List<SpaceResource> findBySpaceId(UUID spaceId);

	List<SpaceResource> findBySpaceIdIn(Collection<UUID> spaceIds);

	List<SpaceResource> findByResourceIdIn(Collection<UUID> resourceIds);

	@Modifying
	@Query("delete from SpaceResource s where s.spaceId = :spaceId")
	void deleteBySpaceId(UUID spaceId);

}
