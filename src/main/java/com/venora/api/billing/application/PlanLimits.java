package com.venora.api.billing.application;

import java.util.Map;
import java.util.Set;

/**
 * What a plan allows. A null limit means unlimited. Limits apply to new additions only; existing records stay after a
 * downgrade.
 */
public record PlanLimits(String planCode, String planName, Integer branches, Integer spaces, Integer staffSeats,
		Set<String> features) {

	public static final String WAITLIST = "waitlist";

	public static final String SERIES = "series";

	public static final String ADVANCED_ANALYTICS = "advanced_analytics";

	public static final String CUSTOM_BRANDING = "custom_branding";

	public boolean allows(String feature) {
		return features.contains(feature);
	}

	public static boolean withinLimit(Integer limit, long currentCount) {
		return limit == null || currentCount < limit;
	}

	public Map<String, Object> describe() {
		return Map.of("plan", planCode, "branches", String.valueOf(branches), "spaces", String.valueOf(spaces),
				"staffSeats", String.valueOf(staffSeats));
	}

}
