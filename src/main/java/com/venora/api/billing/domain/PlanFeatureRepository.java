package com.venora.api.billing.domain;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PlanFeatureRepository extends JpaRepository<PlanFeature, UUID> {

	List<PlanFeature> findByPlanId(UUID planId);

}
