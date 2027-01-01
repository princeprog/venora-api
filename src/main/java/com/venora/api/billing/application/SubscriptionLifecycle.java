package com.venora.api.billing.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.venora.api.billing.domain.Subscription;
import com.venora.api.billing.domain.Subscription.State;
import com.venora.api.billing.domain.SubscriptionEvent;
import com.venora.api.billing.domain.SubscriptionEventRepository;
import com.venora.api.billing.domain.SubscriptionInvoice;
import com.venora.api.billing.domain.SubscriptionInvoiceRepository;
import com.venora.api.billing.domain.SubscriptionRepository;
import com.venora.api.business.application.BusinessService;
import com.venora.api.platform.application.Outbox;

/**
 * Moves subscriptions through their dates: a trial ends, an unpaid renewal gets three days of grace, then expires;
 * a canceled subscription expires at the end of its paid term. Issues renewal invoices a week ahead. Access checks
 * use {@link SubscriptionRules} as well, so they are right between runs.
 */
@Component
public class SubscriptionLifecycle {

	private static final Logger log = LoggerFactory.getLogger(SubscriptionLifecycle.class);

	private final SubscriptionRepository subscriptions;

	private final SubscriptionEventRepository history;

	private final SubscriptionInvoiceRepository invoices;

	private final InvoiceService invoiceService;

	private final PlanService plans;

	private final BusinessService businesses;

	private final Outbox outbox;

	private final TransactionTemplate tx;

	private final Clock clock;

	SubscriptionLifecycle(SubscriptionRepository subscriptions, SubscriptionEventRepository history,
			SubscriptionInvoiceRepository invoices, InvoiceService invoiceService, PlanService plans,
			BusinessService businesses, Outbox outbox, PlatformTransactionManager transactions, Clock clock) {
		this.subscriptions = subscriptions;
		this.history = history;
		this.invoices = invoices;
		this.invoiceService = invoiceService;
		this.plans = plans;
		this.businesses = businesses;
		this.outbox = outbox;
		this.tx = new TransactionTemplate(transactions);
		this.clock = clock;
	}

	/** One transaction per subscription, so one failure does not hold back the rest. */
	@Scheduled(fixedDelayString = "PT5M", initialDelayString = "PT1M")
	public void run() {
		Instant now = clock.instant();
		for (Subscription open : subscriptions.findAllOpen()) {
			try {
				tx.executeWithoutResult(status -> advance(open.getId(), now));
			}
			catch (RuntimeException ex) {
				log.error("Could not advance subscription {}", open.getId(), ex);
			}
		}
	}

	private void advance(UUID subscriptionId, Instant now) {
		Subscription s = subscriptions.lockById(subscriptionId).orElseThrow();
		int graceDays = plans.get(s.getPlanId()).graceDays();
		State from = s.getState();
		switch (from) {
			case TRIALING -> {
				if (!now.isBefore(s.getTrialEnd())) {
					expire(s, from, "Trial ended without a paid term", now);
				}
			}
			case ACTIVE -> {
				if (!now.isBefore(s.getTermEnd())) {
					Instant graceEnd = s.getTermEnd().plus(Duration.ofDays(graceDays));
					if (now.isBefore(graceEnd)) {
						s.enterGrace(graceEnd);
						record(s, from, "Renewal not paid by the end of the term", now);
						announce(s, "billing.past_due", Map.of("graceEnd", graceEnd.toString()));
					}
					else {
						expire(s, from, "Renewal not paid", now);
					}
				}
			}
			case PAST_DUE -> {
				if (!now.isBefore(s.getGraceEnd())) {
					expire(s, from, "Renewal not paid by the end of the grace period", now);
				}
			}
			case CANCELED -> {
				if (!now.isBefore(s.getCancelAt())) {
					expire(s, from, "Canceled by the owner", now);
				}
			}
			case EXPIRED, SUSPENDED -> {
			}
		}
		renewIfDue(s, now);
	}

	/** A week before a continuing term ends (or the trial), the owner gets the next invoice. */
	private void renewIfDue(Subscription s, Instant now) {
		Instant end = switch (s.getState()) {
			case ACTIVE, PAST_DUE -> s.getTermEnd();
			case TRIALING -> s.getTrialEnd();
			default -> null;
		};
		if (end == null || now.isBefore(end.minus(BillingTerms.NOTICE))
				|| invoices.findBySubscriptionIdAndState(s.getId(), SubscriptionInvoice.State.OPEN).isPresent()) {
			return;
		}
		invoiceService.issue(s, now);
	}

	private void expire(Subscription s, State from, String reason, Instant now) {
		s.changeState(State.EXPIRED);
		record(s, from, reason, now);
		announce(s, "billing.expired", Map.of("reason", reason));
	}

	private void record(Subscription s, State from, String reason, Instant now) {
		history.save(new SubscriptionEvent(s, null, from, reason, now, Map.of()));
	}

	private void announce(Subscription s, String topic, Map<String, Object> extra) {
		Map<String, Object> payload = new HashMap<>(extra);
		payload.put("subscriptionId", s.getId().toString());
		payload.put("state", s.getState().name().toLowerCase());
		payload.put("planName", plans.get(s.getPlanId()).name());
		payload.put("businessName", businesses.get(s.getBusinessId()).name());
		outbox.add(s.getBusinessId(), topic, payload);
	}

}
