package com.venora.api.booking.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.booking.domain.BookingLink;
import com.venora.api.booking.domain.BookingLinkRepository;
import com.venora.api.booking.domain.Reservation;
import com.venora.api.booking.domain.ReservationEvent;
import com.venora.api.booking.domain.ReservationEventRepository;
import com.venora.api.booking.domain.ReservationRepository;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.security.CurrentUser;
import com.venora.api.shared.security.Tokens;

/**
 * The booking side of payments, called by the payment module inside its transaction. Proof moves a live hold to
 * review; verified funds that cover the deposit confirm; a rejected proof gets one five-minute correction window.
 */
@Service
public class BookingLifecycle {

	static final Duration REVIEW_WITHIN = Duration.ofMinutes(15);

	static final Duration CORRECTION_WINDOW = Duration.ofMinutes(5);

	private final ReservationRepository reservations;

	private final ReservationEventRepository events;

	private final BookingLinkRepository links;

	private final BookingNotices notices;

	private final BookingViews views;

	private final HoldExpiry expiry;

	private final ApplicationEventPublisher publisher;

	private final Clock clock;

	BookingLifecycle(ReservationRepository reservations, ReservationEventRepository events,
			BookingLinkRepository links, BookingNotices notices, BookingViews views, HoldExpiry expiry,
			ApplicationEventPublisher publisher, Clock clock) {
		this.reservations = reservations;
		this.events = events;
		this.links = links;
		this.notices = notices;
		this.views = views;
		this.expiry = expiry;
		this.publisher = publisher;
		this.clock = clock;
	}

	/** Locks the booking for a payment change and returns what the payment module needs. */
	@Transactional(propagation = Propagation.MANDATORY)
	public BookingRef lock(UUID reservationId) {
		return BookingRef.of(load(reservationId));
	}

	/** The booking behind a guest's private link, locked. Unknown, revoked and expired links all look the same. */
	@Transactional(propagation = Propagation.MANDATORY)
	public BookingRef lockForLink(String token) {
		BookingLink link = links.findByTokenDigest(Tokens.digest(token == null ? "" : token))
			.filter(l -> l.isUsable(clock.instant()))
			.orElseThrow(() -> ApiException.notFound("Booking"));
		return BookingRef.of(load(link.getReservationId()));
	}

	/** The booking behind a guest's private link, for reading. */
	@Transactional(readOnly = true)
	public BookingRef forLink(String token) {
		BookingLink link = links.findByTokenDigest(Tokens.digest(token == null ? "" : token))
			.filter(l -> l.isUsable(clock.instant()))
			.orElseThrow(() -> ApiException.notFound("Booking"));
		return BookingRef.of(reservations.findById(link.getReservationId()).orElseThrow());
	}

	/** Bookings by id, for lists in other modules. */
	@Transactional(readOnly = true)
	public Map<UUID, BookingRef> refs(java.util.Collection<UUID> ids) {
		Map<UUID, BookingRef> result = new HashMap<>();
		reservations.findByIdIn(ids).forEach(r -> result.put(r.getId(), BookingRef.of(r)));
		return result;
	}

	/**
	 * Proof arrived. Returns {@code true} when the slot is still the guest's (a live hold moves to review), and
	 * {@code false} when it came too late: the hold has ended and the money is reviewed only for reconciliation.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean proofSubmitted(UUID reservationId, boolean byStaff, Map<String, Object> attempt) {
		Reservation r = load(reservationId);
		Instant now = clock.instant();
		if (r.holdLapsed(now)) {
			expiry.expire(r, now, "The payment deadline passed.");
		}
		boolean inTime = switch (r.getState()) {
			case HELD -> {
				r.startReview(now.plus(REVIEW_WITHIN));
				record(r, "held", "Proof submitted", now, byStaff);
				yield true;
			}
			case UNDER_REVIEW, CONFIRMED, CHECKED_IN, COMPLETED -> true;
			default -> false;
		};
		Map<String, Object> extra = new HashMap<>(attempt);
		extra.put("late", !inTime);
		notices.announce(r, "payment.submitted", extra);
		return inTime;
	}

	/** Verified money changed. Confirms when it covers the deposit; a partial deposit waits under review. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void fundsVerified(UUID reservationId, Map<String, Object> payment) {
		Reservation r = load(reservationId);
		Instant now = clock.instant();
		long paid = views.balance(r).paid();
		boolean waiting = r.getState() == Reservation.State.HELD || r.getState() == Reservation.State.UNDER_REVIEW;
		if (waiting && paid >= r.getDeposit()) {
			String before = r.getState().value();
			r.confirm();
			publisher.publishEvent(new BookingEvents.Confirmed(r.getBusinessId(), r.getId()));
			record(r, before, "Verified funds cover the deposit", now, true);
			notices.announce(r, "payment.approved", payment);
			notices.announce(r, "booking.confirmed", Map.of());
			return;
		}
		if (r.getState() == Reservation.State.HELD) {
			r.startReview(now.plus(REVIEW_WITHIN));
			record(r, "held", "Part of the deposit verified", now, true);
		}
		notices.announce(r, "payment.approved", payment);
	}

	/** A proof was rejected. Without verified money or other waiting proof: one correction window, then expiry. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void proofRejected(UUID reservationId, boolean otherProofWaiting, String reason) {
		Reservation r = load(reservationId);
		Instant now = clock.instant();
		if (r.getState() != Reservation.State.UNDER_REVIEW || otherProofWaiting || views.balance(r).paid() > 0) {
			notices.announce(r, "payment.rejected", Map.of("reason", reason));
			return;
		}
		if (r.correctionUsed()) {
			expiry.expire(r, now, "The corrected proof was not accepted: " + reason);
			notices.announce(r, "payment.rejected", Map.of("reason", reason));
			return;
		}
		Instant until = now.plus(CORRECTION_WINDOW);
		if (until.isAfter(r.getStartsAt()) && r.getStartsAt().isAfter(now)) {
			until = r.getStartsAt();
		}
		if (!until.isAfter(now)) {
			expiry.expire(r, now, "The proof was not accepted and the booking time has arrived.");
			notices.announce(r, "payment.rejected", Map.of("reason", reason));
			return;
		}
		r.reopenForCorrection(until);
		record(r, "under_review", "Proof not accepted: " + reason, now, true);
		notices.announce(r, "payment.rejected", Map.of("reason", reason, "correctionUntil", until.toString()));
	}

	/** Charges or refunds changed; tells the calendar and, for refunds, the guest. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void balanceChanged(UUID reservationId, String topic, Map<String, Object> extra) {
		notices.announce(load(reservationId), topic, extra);
	}

	private void record(Reservation r, String before, String reason, Instant now, boolean byStaff) {
		events.save(new ReservationEvent(r, before, byStaff ? CurrentUser.findId().orElse(null) : null,
				byStaff ? "staff" : "guest", reason, now));
	}

	private Reservation load(UUID reservationId) {
		return reservations.lockById(reservationId).orElseThrow(() -> ApiException.notFound("Booking"));
	}

	/** A booking as other modules see it. */
	public record BookingRef(UUID id, UUID businessId, UUID branchId, UUID spaceId, UUID customerId,
			String reference, String state, long total, long deposit, Instant startsAt, Instant endsAt,
			Instant holdUntil) {

		static BookingRef of(Reservation r) {
			return new BookingRef(r.getId(), r.getBusinessId(), r.getBranchId(), r.getSpaceId(), r.getCustomerId(),
					r.getReference(), r.getState().value(), r.getTotal(), r.getDeposit(), r.getStartsAt(),
					r.getEndsAt(), r.getHoldUntil());
		}

		public boolean ended() {
			return "expired".equals(state) || "canceled".equals(state);
		}

	}

}
