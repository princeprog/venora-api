package com.venora.api.venue.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PricingRuleRepository extends JpaRepository<PricingRule, UUID> {

	List<PricingRule> findBySpaceIdOrderByValidFromAscPriorityDesc(UUID spaceId);

	Optional<PricingRule> findByIdAndBusinessId(UUID id, UUID businessId);

}
