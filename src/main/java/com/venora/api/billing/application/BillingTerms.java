package com.venora.api.billing.application;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

import com.venora.api.billing.domain.Subscription;
import com.venora.api.billing.domain.Subscription.State;

/** Term dates for Venora's own billing, which runs on Philippine time. Every plan is billed monthly. */
final class BillingTerms {

	static final ZoneId ZONE = ZoneId.of("Asia/Manila");

	/** Renewal invoices are issued this long before the paid term ends. */
	static final Duration NOTICE = Duration.ofDays(7);

	private BillingTerms() {
	}

	/**
	 * Where the next paid term starts. A continuing subscription keeps its dates: the term follows the current term
	 * (even when the renewal is late but still in grace) or the trial. An expired one starts when it is paid.
	 */
	static Instant nextStart(Subscription s, Instant now, int graceDays) {
		State effective = SubscriptionRules.effectiveState(s, now, graceDays);
		Instant anchor;
		Duration slack;
		if (s.getTermEnd() != null) {
			anchor = s.getTermEnd();
			slack = Duration.ofDays(graceDays);
		}
		else {
			anchor = s.getTrialEnd();
			slack = Duration.ZERO;
		}
		if (anchor == null || effective == State.EXPIRED || !anchor.plus(slack).isAfter(now)) {
			return now;
		}
		return anchor;
	}

	static Instant end(Instant start) {
		return start.atZone(ZONE).plusMonths(1).toInstant();
	}

	static LocalDate date(Instant at) {
		return at.atZone(ZONE).toLocalDate();
	}

}
