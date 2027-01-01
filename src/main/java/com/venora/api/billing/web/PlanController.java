package com.venora.api.billing.web;

import java.util.List;
import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.venora.api.billing.application.PlanService;
import com.venora.api.billing.application.PlanService.PlanView;
import com.venora.api.billing.application.SubscriptionService;
import com.venora.api.billing.application.SubscriptionService.SubscriptionView;
import com.venora.api.shared.error.ApiException;

import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Plans and subscription")
@RestController
class PlanController {

	private final PlanService plans;

	private final SubscriptionService subscriptions;

	PlanController(PlanService plans, SubscriptionService subscriptions) {
		this.plans = plans;
		this.subscriptions = subscriptions;
	}

	/** Public list of current plans with prices in centavos and limits. */
	@GetMapping("/api/v1/plans")
	List<PlanView> plans() {
		return plans.available();
	}

	@GetMapping("/api/v1/businesses/{businessId}/subscription")
	SubscriptionView subscription(@PathVariable UUID businessId) {
		return subscriptions.currentForMember(businessId)
			.orElseThrow(() -> ApiException.notFound("Subscription"));
	}

	@GetMapping("/api/v1/admin/businesses/{businessId}/subscription")
	SubscriptionView adminSubscription(@PathVariable UUID businessId) {
		return subscriptions.current(businessId).orElseThrow(() -> ApiException.notFound("Subscription"));
	}

}
