package com.venora.api.billing.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.billing.domain.Subscription;
import com.venora.api.billing.domain.Subscription.State;
import com.venora.api.billing.domain.SubscriptionEvent;
import com.venora.api.billing.domain.SubscriptionEventRepository;
import com.venora.api.billing.domain.SubscriptionRepository;
import com.venora.api.business.application.BusinessEvents.BusinessActivated;
import com.venora.api.business.application.BusinessService;
import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.platform.application.Outbox;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.security.CurrentUser;

/** The business's subscription to Venora. Never mixed with guest rental payments. */
@Service
public class SubscriptionService {

	private final SubscriptionRepository subscriptions;

	private final SubscriptionEventRepository history;

	private final PlanService plans;

	private final BusinessAccess access;

	private final InvoiceService invoices;

	private final ActivityRecorder activity;

	private final Outbox outbox;

	private final BusinessService businesses;

	private final Clock clock;

	SubscriptionService(SubscriptionRepository subscriptions, SubscriptionEventRepository history, PlanService plans,
			BusinessAccess access, InvoiceService invoices, ActivityRecorder activity, Outbox outbox,
			BusinessService businesses, Clock clock) {
		this.subscriptions = subscriptions;
		this.history = history;
		this.plans = plans;
		this.access = access;
		this.invoices = invoices;
		this.activity = activity;
		this.outbox = outbox;
		this.businesses = businesses;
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

	/**
	 * The owner stops renewal. A paid term or trial keeps working until it ends; a past-due subscription ends now.
	 * The open invoice is voided unless money was already verified against it.
	 */
	@Transactional
	public SubscriptionView cancel(UUID businessId, String reason) {
		access.require(businessId, Permissions.BILLING_MANAGE);
		Subscription s = lockOpen(businessId);
		Instant now = clock.instant();
		State from = s.getState();
		Instant at = switch (SubscriptionRules.effectiveState(s, now, grace(s))) {
			case ACTIVE -> s.getTermEnd();
			case TRIALING -> s.getTrialEnd();
			case PAST_DUE -> now;
			default -> throw ApiException.conflict("not_cancelable",
					"Only a trial, active or past-due subscription can be canceled.");
		};
		s.scheduleCancel(at);
		invoices.voidOpen(s, "Subscription canceled");
		String why = clean(reason);
		history.save(new SubscriptionEvent(s, CurrentUser.id(), from, why == null ? "Canceled by the owner" : why, now,
				Map.of("cancelAt", at.toString())));
		activity.record(businessId, "subscription.canceled", "subscription", s.getId(),
				Map.of("state", from.name().toLowerCase()), Map.of("state", "canceled", "cancelAt", at.toString()),
				why);
		return view(s, now);
	}

	/** Takes back a cancellation before it takes effect. */
	@Transactional
	public SubscriptionView resume(UUID businessId) {
		access.require(businessId, Permissions.BILLING_MANAGE);
		Subscription s = lockOpen(businessId);
		Instant now = clock.instant();
		if (s.getState() != State.CANCELED || s.getCancelAt() == null || !s.getCancelAt().isAfter(now)) {
			throw ApiException.conflict("not_resumable",
					"Only a cancellation that has not taken effect yet can be taken back. Renew instead.");
		}
		s.resume(s.getTermEnd() != null ? State.ACTIVE : State.TRIALING);
		history.save(new SubscriptionEvent(s, CurrentUser.id(), State.CANCELED, "Cancellation taken back", now,
				Map.of()));
		activity.record(businessId, "subscription.resumed", "subscription", s.getId(), Map.of("state", "canceled"),
				Map.of("state", s.getState().name().toLowerCase()), null);
		return view(s, now);
	}

	/**
	 * Changes the plan at once. Existing records stay when the new limits are lower; the limits apply to new
	 * additions. The new price applies from the next invoice, so an unpaid open invoice is voided and reissued.
	 */
	@Transactional
	public SubscriptionView changePlan(UUID businessId, String planCode) {
		access.require(businessId, Permissions.BILLING_MANAGE);
		Subscription s = lockOpen(businessId);
		var current = plans.get(s.getPlanId());
		var next = plans.current(planCode == null ? "" : planCode.strip(), current.cycle());
		Instant now = clock.instant();
		if (next.id().equals(s.getPlanId())) {
			return view(s, now);
		}
		s.changePlan(next.id());
		invoices.voidOpen(s, "Plan changed to " + next.name());
		history.save(new SubscriptionEvent(s, CurrentUser.id(), s.getState(), "Plan changed", now,
				Map.of("fromPlan", current.code(), "toPlan", next.code())));
		activity.record(businessId, "subscription.plan_changed", "subscription", s.getId(),
				Map.of("plan", current.code()), Map.of("plan", next.code()), null);
		return view(s, now);
	}

	/** Platform team decision with a recorded reason. Suspension takes precedence over every other state. */
	@Transactional
	public SubscriptionView suspend(UUID businessId, String reason) {
		CurrentUser.requirePlatformAdmin();
		String why = requireReason(reason);
		Subscription s = lockOpen(businessId);
		if (s.getState() == State.SUSPENDED) {
			throw ApiException.conflict("already_suspended", "This subscription is already suspended.");
		}
		Instant now = clock.instant();
		State from = s.getState();
		s.changeState(State.SUSPENDED);
		history.save(new SubscriptionEvent(s, CurrentUser.id(), from, why, now, Map.of()));
		activity.record(businessId, "subscription.suspended", "subscription", s.getId(),
				Map.of("state", from.name().toLowerCase()), Map.of("state", "suspended"), why);
		announce(s, "billing.suspended", Map.of("reason", why));
		return view(s, now);
	}

	/** Lifts a suspension; the state follows the dates as if it had never been suspended. */
	@Transactional
	public SubscriptionView unsuspend(UUID businessId, String reason) {
		CurrentUser.requirePlatformAdmin();
		String why = requireReason(reason);
		Subscription s = lockOpen(businessId);
		if (s.getState() != State.SUSPENDED) {
			throw ApiException.conflict("not_suspended", "This subscription is not suspended.");
		}
		Instant now = clock.instant();
		int graceDays = grace(s);
		if (s.getTermEnd() != null) {
			if (now.isBefore(s.getTermEnd())) {
				s.changeState(s.getCancelAt() != null ? State.CANCELED : State.ACTIVE);
			}
			else if (now.isBefore(s.getTermEnd().plus(Duration.ofDays(graceDays)))) {
				s.enterGrace(s.getTermEnd().plus(Duration.ofDays(graceDays)));
			}
			else {
				s.changeState(State.EXPIRED);
			}
		}
		else if (s.getTrialEnd() != null && now.isBefore(s.getTrialEnd())) {
			s.changeState(s.getCancelAt() != null ? State.CANCELED : State.TRIALING);
		}
		else {
			s.changeState(State.EXPIRED);
		}
		history.save(new SubscriptionEvent(s, CurrentUser.id(), State.SUSPENDED, why, now, Map.of()));
		activity.record(businessId, "subscription.unsuspended", "subscription", s.getId(),
				Map.of("state", "suspended"), Map.of("state", s.getState().name().toLowerCase()), why);
		return view(s, now);
	}

	/** State changes, newest first, for the owner or the platform team. */
	@Transactional(readOnly = true)
	public List<HistoryItem> history(UUID businessId) {
		if (!CurrentUser.require().platformAdmin()) {
			access.require(businessId, Permissions.BILLING_MANAGE);
		}
		return subscriptions.findOpen(businessId)
			.map(s -> history.findBySubscriptionIdOrderByEffectiveAtDesc(s.getId())
				.stream()
				.map(e -> new HistoryItem(e.getFromState() == null ? null : e.getFromState().name().toLowerCase(),
						e.getToState().name().toLowerCase(), e.getReason(), e.getEffectiveAt(), e.getActorId(),
						e.getDetails()))
				.toList())
			.orElse(List.of());
	}

	private Subscription lockOpen(UUID businessId) {
		return subscriptions.lockOpen(businessId)
			.orElseThrow(() -> ApiException.conflict("business_not_active",
					"This business is not active yet. The platform team must approve its owner first."));
	}

	private int grace(Subscription s) {
		return plans.get(s.getPlanId()).graceDays();
	}

	private void announce(Subscription s, String topic, Map<String, Object> extra) {
		Map<String, Object> payload = new HashMap<>(extra);
		payload.put("subscriptionId", s.getId().toString());
		payload.put("state", s.getState().name().toLowerCase());
		payload.put("planName", plans.get(s.getPlanId()).name());
		payload.put("businessName", businesses.get(s.getBusinessId()).name());
		outbox.add(s.getBusinessId(), topic, payload);
	}

	private static String requireReason(String reason) {
		String why = clean(reason);
		if (why == null) {
			throw ApiException.invalidField("reason", "Record the reason.");
		}
		return why;
	}

	private static String clean(String text) {
		return text == null || text.isBlank() ? null : text.strip();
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

	public record HistoryItem(String fromState, String toState, String reason, Instant effectiveAt, UUID actorId,
			Map<String, Object> details) {
	}

	/** @param planPrice centavos per month */
	public record SubscriptionView(UUID id, UUID businessId, String planCode, String planName, long planPrice,
			String state, String effectiveState, Instant trialStart, Instant trialEnd, Instant termStart,
			Instant termEnd, Instant graceEnd, Instant cancelAt, boolean allowsNewWork, PlanLimits limits) {
	}

}
