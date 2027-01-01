package com.venora.api.play.domain;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PlayerProfileRepository extends JpaRepository<PlayerProfile, UUID> {

	Optional<PlayerProfile> findByUserId(UUID userId);

}
