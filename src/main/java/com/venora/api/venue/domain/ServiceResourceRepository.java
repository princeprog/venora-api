package com.venora.api.venue.domain;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface ServiceResourceRepository extends JpaRepository<ServiceResource, UUID> {

	List<ServiceResource> findByServiceIdIn(Collection<UUID> serviceIds);

	@Modifying
	@Query("delete from ServiceResource s where s.serviceId = :serviceId")
	void deleteByServiceId(UUID serviceId);

}
