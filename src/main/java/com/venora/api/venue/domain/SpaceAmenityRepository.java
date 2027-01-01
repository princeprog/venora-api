package com.venora.api.venue.domain;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface SpaceAmenityRepository extends JpaRepository<SpaceAmenity, UUID> {

	List<SpaceAmenity> findBySpaceIdIn(Collection<UUID> spaceIds);

	@Modifying
	@Query("delete from SpaceAmenity a where a.spaceId = :spaceId")
	void deleteBySpaceId(UUID spaceId);

}
