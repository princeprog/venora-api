package com.venora.api.access.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RoleRepository extends JpaRepository<Role, UUID> {

	List<Role> findByBusinessIdOrderByName(UUID businessId);

	Optional<Role> findByIdAndBusinessId(UUID id, UUID businessId);

	Optional<Role> findByBusinessIdAndKindAndEditableFalse(UUID businessId, Role.Kind kind);

	boolean existsByBusinessIdAndNameIgnoreCase(UUID businessId, String name);

}
