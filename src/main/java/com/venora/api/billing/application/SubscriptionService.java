package com.venora.api.billing.application;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.application.BusinessAccess;
import com.venora.api.billing.domain.Subscription;
import com.venora.api.billing.domain.SubscriptionEvent;
import com.venora.api.billing.domain.SubscriptionEventRepository;
import com.venora.api.billing.domain.SubscriptionRepository;
import com.venora.api.business.application.BusinessEvents.BusinessActivated;
import com.venora.api.shared.error.ApiException;

/** The business's subscription to Venora. Never mixed with guest rental payments. */
@Service
public class SubscriptionService {

	private final SubscriptionRepository subscriptions;

	private final SubscriptionEventRepository history;

	private final PlanService plans;

	private final BusinessAccess access;

	private final Clock clock;

	SubscriptionService(SubscriptionRepository subscriptions, SubscriptionEventRepository history, PlanService plans,
			BusinessAccess access, Clock clock) {
		this.subscriptions = subscriptions;
		this.history = history;
		this.plans = plans;
		this.access = access;
		this.clock = clock;
	}

	/** The trial starts when the first owner is approved, and never again for this business. */
	@EventListener
	void onBusinessActivated(BusinessActivated event) {
		if (subscriptions.existsByBusinessId(event.businessId())) {
			return;
		}
		var plan = plans.get(event.initialPlanId());
		Subscription trial = subscriptions
			.saveAndFlush(Subscription.trial(event.businessId(), plan.id(), event.at(), plan.trialDays()));
		history.save(new SubscriptionEvent(trial, null, null, "First owner approved", event.at(),
				Map.of("trialDays", plan.trialDays())));
	}

	/** Any member sees the subscription summary, so the app can warn about renewal. */
	@Transactional(readOnly = true)
	public Optional<SubscriptionView> currentForMember(UUID businessId) {
		access.member(businessId);
		return current(businessId);
	}

	@Transactional(readOnly = true)
	public Optional<SubscriptionView> current(UUID businessId) {
		return subscriptions.findOpen(businessId).map(s -> view(s, Instant.now(clock)));
	}

	/** Limits of the current plan. Businesses without a subscription (still pending) get none. */
	@Transactional(readOnly = true)
	public PlanLimits limitsFor(UUID businessId) {
		return subscriptions.findOpen(businessId)
			.map(s -> plans.limits(s.getPlanId()))
			.orElseThrow(() -> ApiException.conflict("business_not_active",
					"This business is not active yet. The platform team must approve its owner first."));
	}

	/**
	 * Expired or suspended businesses keep sign-in, existing bookings, exports and renewal, but cannot add new
	 * reservations, spaces or staff.
	 */
	@Transactional(readOnly = true)
	public void requireNewWorkAllowed(UUID businessId) {
		SubscriptionView view = current(businessId).orElseThrow(() -> ApiException.conflict("business_not_active",
				"This business is not active yet. The platform team must approve its owner first."));
		if (!view.allowsNewWork()) {
			throw ApiException.conflict("subscription_inactive",
					"The subscription is " + view.effectiveState().replace('_', ' ')
							+ ". Renew it to add new bookings, spaces or staff.");
		}
	}

	SubscriptionView view(Subscription s, Instant now) {
		var plan = plans.get(s.getPlanId());
		var state = SubscriptionRules.effectiveState(s, now, plan.graceDays());
		String effective = state.name().toLowerCase();
		return new SubscriptionView(s.getId(), s.getBusinessId(), plan.code(), plan.name(), plan.price(),
				s.getState().name().toLowerCase(), effective, s.getTrialStart(), s.getTrialEnd(), s.getTermStart(),
				s.getTermEnd(), s.getGraceEnd(), s.getCancelAt(), SubscriptionRules.allowsNewWork(state),
				plan.limits());
	}

	/** @param planPrice centavos per month */
	public record SubscriptionView(UUID id, UUID businessId, String planCode, String planName, long planPrice,
			String state, String effectiveState, Instant trialStart, Instant trialEnd, Instant termStart,
			Instant termEnd, Instant graceEnd, Instant cancelAt, boolean allowsNewWork, PlanLimits limits) {
	}

}
