package com.venora.api.reporting.application;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.billing.application.PlanLimits;
import com.venora.api.billing.application.PlanService;
import com.venora.api.billing.application.SubscriptionService;
import com.venora.api.shared.error.ApiException;

/**
 * What changing plans would mean before the owner confirms it. Existing records stay after a downgrade and the lower
 * limits apply to new additions only, so this lists where the business would be over a limit (no new ones until it
 * is below) and which features stop for new work.
 */
@Service
public class PlanChangePreview {

	private static final Map<String, String> FEATURE_NAMES = Map.of(PlanLimits.WAITLIST, "Waiting list",
			PlanLimits.SERIES, "Repeat bookings", PlanLimits.ADVANCED_ANALYTICS, "Detailed reports",
			PlanLimits.CUSTOM_BRANDING, "Custom branding");

	private static final Map<String, String> FEATURE_EFFECTS = Map.of(PlanLimits.WAITLIST,
			"Guests already waiting keep their place until their time passes; nobody new can join.",
			PlanLimits.SERIES, "Repeat bookings already made stay booked; no new ones can be made.",
			PlanLimits.ADVANCED_ANALYTICS, "The cancellations, sales channel and refund reports close.",
			PlanLimits.CUSTOM_BRANDING,
			"Your brand color and welcome text are kept but no longer shown on the booking page.");

	private final PlanService plans;

	private final SubscriptionService subscriptions;

	private final BusinessAccess access;

	private final JdbcClient jdbc;

	private final Clock clock;

	PlanChangePreview(PlanService plans, SubscriptionService subscriptions, BusinessAccess access, JdbcClient jdbc,
			Clock clock) {
		this.plans = plans;
		this.subscriptions = subscriptions;
		this.access = access;
		this.jdbc = jdbc;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public Preview preview(UUID businessId, String planCode) {
		access.require(businessId, Permissions.BILLING_MANAGE);
		var current = subscriptions.current(businessId)
			.orElseThrow(() -> ApiException.conflict("business_not_active", "This business has no subscription yet."));
		PlanLimits now = current.limits();
		var next = plans.current(planCode == null ? "" : planCode.strip(), plans.get(planIdOf(current.id())).cycle());
		PlanLimits after = next.limits();
		List<OverLimit> over = new ArrayList<>();
		check(over, "branches", "Branches", after.branches(), jdbc.sql("""
				select count(*) from business.branches where business_id = :business and active
				""").param("business", businessId).query(Long.class).single());
		check(over, "spaces", "Bookable spaces", after.spaces(), jdbc.sql("""
				select count(*) from venue.spaces where business_id = :business and status <> 'archived'
				""").param("business", businessId).query(Long.class).single());
		check(over, "staffSeats", "Staff seats", after.staffSeats(), jdbc.sql("""
				select count(*) from access.business_members m join access.roles r on r.id = m.role_id
				where m.business_id = :business and m.status = 'active' and r.kind <> 'owner'
				""").param("business", businessId).query(Long.class).single());
		List<FeatureLost> lost = new ArrayList<>();
		for (String feature : List.of(PlanLimits.WAITLIST, PlanLimits.SERIES, PlanLimits.ADVANCED_ANALYTICS,
				PlanLimits.CUSTOM_BRANDING)) {
			if (now.allows(feature) && !after.allows(feature)) {
				lost.add(new FeatureLost(feature, FEATURE_NAMES.get(feature), FEATURE_EFFECTS.get(feature),
						inUse(businessId, feature)));
			}
		}
		return new Preview(now.planCode(), next.code(), next.name(), next.price(), over, lost,
				current.termEnd() == null ? current.trialEnd() : current.termEnd());
	}

	private UUID planIdOf(UUID subscriptionId) {
		return jdbc.sql("select plan_id from billing.subscriptions where id = :id")
			.param("id", subscriptionId)
			.query(UUID.class)
			.single();
	}

	/** How much of a feature the business uses now, so the owner sees what the change touches. */
	private long inUse(UUID businessId, String feature) {
		return switch (feature) {
			case PlanLimits.WAITLIST -> jdbc.sql("""
					select count(*) from booking.waitlist_entries
					where business_id = :business and state in ('waiting', 'offered') and ends_at > :now
					""").param("business", businessId).param("now", java.sql.Timestamp.from(clock.instant()))
				.query(Long.class).single();
			case PlanLimits.SERIES -> jdbc.sql("""
					select count(*) from booking.reservations
					where business_id = :business and series_id is not null and starts_at > :now
					  and state in ('held', 'under_review', 'confirmed')
					""").param("business", businessId).param("now", java.sql.Timestamp.from(clock.instant()))
				.query(Long.class).single();
			case PlanLimits.CUSTOM_BRANDING -> jdbc.sql("""
					select count(*) from business.businesses
					where id = :business and (brand_color is not null or welcome_text is not null)
					""").param("business", businessId).query(Long.class).single();
			default -> 0;
		};
	}

	private static void check(List<OverLimit> over, String key, String label, Integer limit, long count) {
		if (limit != null && count > limit) {
			over.add(new OverLimit(key, label, count, limit));
		}
	}

	/** {@code current} is what the business has now; nothing is removed, but no new ones until below the limit. */
	public record OverLimit(String key, String label, long current, int limit) {
	}

	/** {@code inUse}: open waiting-list entries, future repeat-booking dates, or 1 when branding is set. */
	public record FeatureLost(String key, String label, String effect, long inUse) {
	}

	/** {@code price} in centavos, charged from the next invoice. */
	public record Preview(String fromPlan, String toPlan, String toPlanName, long price, List<OverLimit> overLimits,
			List<FeatureLost> featuresLost, java.time.Instant currentPeriodEnds) {
	}

}
