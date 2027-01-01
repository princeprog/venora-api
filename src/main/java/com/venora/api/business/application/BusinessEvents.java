package com.venora.api.business.application;

import java.time.Instant;
import java.util.UUID;

/** Events the business module publishes. Listeners run in the same transaction. */
public final class BusinessEvents {

	private BusinessEvents() {
	}

	public record BusinessCreated(UUID businessId) {
	}

	/** The first owner was approved. Fired once per business. */
	public record BusinessActivated(UUID businessId, UUID initialPlanId, Instant at) {
	}

}
