package com.venora.api.billing.domain;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SubscriptionEventRepository extends JpaRepository<SubscriptionEvent, UUID> {

	List<SubscriptionEvent> findBySubscriptionIdOrderByEffectiveAtDesc(UUID subscriptionId);

}
