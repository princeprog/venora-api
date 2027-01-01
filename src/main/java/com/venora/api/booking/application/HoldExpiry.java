package com.venora.api.booking.application;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.booking.domain.AllocationRepository;
import com.venora.api.booking.domain.Reservation;
import com.venora.api.booking.domain.ReservationEvent;
import com.venora.api.booking.domain.ReservationEventRepository;
import com.venora.api.booking.domain.ReservationRepository;
import com.venora.api.venue.application.StockService;

/**
 * Time-driven booking changes: unpaid holds and lapsed correction windows expire, overdue proof reviews are raised to
 * managers, and a partly paid booking still under review expires at its start time unless proof is waiting.
 */
@Service
public class HoldExpiry {

	private final ReservationRepository reservations;

	private final AllocationRepository allocations;

	private final ReservationEventRepository events;

	private final BookingNotices notices;

	private final ObjectProvider<ReservationBalances> balances;

	private final ApplicationEventPublisher publisher;

	private final StockService stock;

	private final Clock clock;

	HoldExpiry(ReservationRepository reservations, AllocationRepository allocations, ReservationEventRepository events,
			BookingNotices notices, ObjectProvider<ReservationBalances> balances, ApplicationEventPublisher publisher,
			StockService stock, Clock clock) {
		this.stock = stock;
		this.reservations = reservations;
		this.allocations = allocations;
		this.events = events;
		this.notices = notices;
		this.balances = balances;
		this.publisher = publisher;
		this.clock = clock;
	}

	@Scheduled(fixedDelayString = "PT20S", initialDelayString = "PT15S")
	public void run() {
		expireDue();
		escalateOverdueReviews();
		expireStartedReviews();
	}

	@Transactional
	public int expireDue() {
		Instant now = clock.instant();
		List<Reservation> due = reservations.lockDueHolds(now, 100);
		due.forEach(r -> expire(r, now, "The payment deadline passed."));
		return due.size();
	}

	/** Proof waiting longer than 15 minutes: managers are told once. The slot stays blocked. */
	@Transactional
	public int escalateOverdueReviews() {
		Instant now = clock.instant();
		List<Reservation> overdue = reservations.lockOverdueReviews(now);
		for (Reservation r : overdue) {
			r.markEscalated(now);
			notices.announce(r, "review.overdue", Map.of());
		}
		return overdue.size();
	}

	/** A booking still under review at its start time expires, unless a proof is waiting for a decision. */
	@Transactional
	public int expireStartedReviews() {
		Instant now = clock.instant();
		ReservationBalances provider = balances.getIfAvailable();
		int expired = 0;
		for (Reservation r : reservations.lockStartedReviews(now)) {
			if (provider != null && provider.hasPendingReview(r.getId())) {
				continue;
			}
			expire(r, now, "The deposit was not covered by the start time.");
			expired++;
		}
		return expired;
	}

	/** Called by a claim, after locking the resources, so a lapsed hold never blocks a new guest. */
	@Transactional(propagation = Propagation.MANDATORY)
	void releaseLapsed(Collection<UUID> resourceIds, Instant from, Instant to) {
		if (resourceIds.isEmpty()) {
			return;
		}
		Instant now = clock.instant();
		reservations.lockLapsedHolds(resourceIds, from, to, now)
			.forEach(r -> expire(r, now, "The payment deadline passed."));
	}

	@Transactional(propagation = Propagation.MANDATORY)
	void expire(Reservation r, Instant now, String reason) {
		String before = r.getState().value();
		r.expire();
		allocations.findByReservationIdAndReleasedAtIsNull(r.getId()).forEach(a -> a.release(now));
		stock.giveBack(r.getBusinessId(), r.getId());
		events.save(new ReservationEvent(r, before, null, "system", reason, now));
		publisher.publishEvent(new BookingEvents.Expired(r.getBusinessId(), r.getId()));
		notices.announce(r, "booking.expired", Map.of("reason", reason));
	}

}
