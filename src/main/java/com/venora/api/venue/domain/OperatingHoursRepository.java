package com.venora.api.venue.domain;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface OperatingHoursRepository extends JpaRepository<OperatingHours, UUID> {

	@Query("select h from OperatingHours h where h.branchId = :branchId and h.spaceId is null order by h.effectiveFrom, h.weekday, h.opens")
	List<OperatingHours> findBranchHours(UUID branchId);

	@Query("select h from OperatingHours h where h.spaceId = :spaceId order by h.effectiveFrom, h.weekday, h.opens")
	List<OperatingHours> findSpaceHours(UUID spaceId);

}
