package com.venora.api.billing.application;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.billing.domain.PlanFeature;
import com.venora.api.billing.domain.PlanFeatureRepository;
import com.venora.api.billing.domain.PlanRepository;
import com.venora.api.billing.domain.SubscriptionPlan;
import com.venora.api.shared.error.ApiException;

@Service
public class PlanService {

	private final PlanRepository plans;

	private final PlanFeatureRepository features;

	PlanService(PlanRepository plans, PlanFeatureRepository features) {
		this.plans = plans;
		this.features = features;
	}

	@Transactional(readOnly = true)
	public List<PlanView> available() {
		return plans.findAllCurrent().stream().map(this::view).toList();
	}

	/** The newest available version of a plan. */
	@Transactional(readOnly = true)
	public PlanView current(String code, String cycle) {
		return plans.findCurrent(code, cycle)
			.map(this::view)
			.orElseThrow(() -> ApiException.invalidField("planCode", "Choose an available plan."));
	}

	@Transactional(readOnly = true)
	public PlanView get(UUID planId) {
		return plans.findById(planId).map(this::view).orElseThrow(() -> ApiException.notFound("Plan"));
	}

	@Transactional(readOnly = true)
	public PlanLimits limits(UUID planId) {
		return view(plans.findById(planId).orElseThrow(() -> ApiException.notFound("Plan"))).limits();
	}

	private PlanView view(SubscriptionPlan plan) {
		Integer branches = null;
		Integer spaces = null;
		Integer seats = null;
		Set<String> enabled = new HashSet<>();
		for (PlanFeature feature : features.findByPlanId(plan.getId())) {
			switch (feature.getFeatureCode()) {
				case "branches" -> branches = feature.getLimitValue();
				case "spaces" -> spaces = feature.getLimitValue();
				case "staff_seats" -> seats = feature.getLimitValue();
				default -> {
					if (feature.isEnabled()) {
						enabled.add(feature.getFeatureCode());
					}
				}
			}
		}
		PlanLimits limits = new PlanLimits(plan.getCode(), plan.getName(), branches, spaces, seats, Set.copyOf(enabled));
		return new PlanView(plan.getId(), plan.getCode(), plan.getVersion(), plan.getName(), plan.getCycle(),
				plan.getPrice(), plan.getCurrency(), plan.getTrialDays(), plan.getGraceDays(), limits);
	}

	/** @param price centavos */
	public record PlanView(UUID id, String code, int version, String name, String cycle, long price, String currency,
			int trialDays, int graceDays, PlanLimits limits) {
	}

}
