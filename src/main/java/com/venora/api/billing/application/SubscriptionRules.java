package com.venora.api.billing.application;

import java.time.Duration;
import java.time.Instant;

import com.venora.api.billing.domain.Subscription;
import com.venora.api.billing.domain.Subscription.State;

/**
 * Time-aware state, so access is right even between scheduled job runs. Suspension always wins. Only an unpaid
 * renewal gets grace; an ended trial expires at once.
 */
final class SubscriptionRules {

	private SubscriptionRules() {
	}

	static State effectiveState(Subscription s, Instant now, int graceDays) {
		return switch (s.getState()) {
			case SUSPENDED, EXPIRED -> s.getState();
			case TRIALING -> passed(s.getTrialEnd(), now) ? State.EXPIRED : State.TRIALING;
			case ACTIVE -> {
				if (!passed(s.getTermEnd(), now)) {
					yield State.ACTIVE;
				}
				yield passed(s.getTermEnd().plus(Duration.ofDays(graceDays)), now) ? State.EXPIRED : State.PAST_DUE;
			}
			case PAST_DUE -> passed(s.getGraceEnd(), now) ? State.EXPIRED : State.PAST_DUE;
			case CANCELED -> passed(s.getCancelAt(), now) ? State.EXPIRED : State.CANCELED;
		};
	}

	static boolean allowsNewWork(State effective) {
		return effective != State.EXPIRED && effective != State.SUSPENDED;
	}

	private static boolean passed(Instant at, Instant now) {
		return at != null && !now.isBefore(at);
	}

}
