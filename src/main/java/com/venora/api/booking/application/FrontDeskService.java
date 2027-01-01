package com.venora.api.booking.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.venora.api.access.application.AccessContext;
import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.booking.application.AvailabilityService.Window;
import com.venora.api.booking.application.BookingSpaces.Ctx;
import com.venora.api.booking.application.BookingViews.ReservationView;
import com.venora.api.booking.application.ReservationBalances.Balance;
import com.venora.api.booking.domain.Allocation;
import com.venora.api.booking.domain.AllocationRepository;
import com.venora.api.booking.domain.CheckIn;
import com.venora.api.booking.domain.CheckInRepository;
import com.venora.api.booking.domain.Quote;
import com.venora.api.booking.domain.QuoteRepository;
import com.venora.api.booking.domain.Reservation;
import com.venora.api.booking.domain.ReservationChange;
import com.venora.api.booking.domain.ReservationChangeRepository;
import com.venora.api.booking.domain.ReservationEvent;
import com.venora.api.booking.domain.ReservationEventRepository;
import com.venora.api.booking.domain.ReservationItem;
import com.venora.api.booking.domain.ReservationItemRepository;
import com.venora.api.booking.domain.ReservationRepository;
import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.persistence.AdvisoryLocks;
import com.venora.api.venue.application.PolicyService.PolicyView;
import com.venora.api.venue.application.PricingService;
import com.venora.api.venue.application.SpaceService;
import com.venora.api.venue.application.StockService;

/**
 * Front desk actions on one booking: check-in, completion, no-show, cancellation, moves, extensions and manager
 * exceptions. Every action checks the caller's permission at the booking's branch. A move or extension secures the
 * new resources and price before swapping allocations in one transaction, so a failure leaves the original intact.
 */
@Service
public class FrontDeskService {

	static final Duration CHECK_IN_OPENS = Duration.ofMinutes(60);

	private static final int MAX_EXTENSION_MIN = 240;

	private final ReservationRepository reservations;

	private final AllocationRepository allocations;

	private final ReservationEventRepository events;

	private final ReservationChangeRepository changes;

	private final ReservationItemRepository items;

	private final CheckInRepository checkIns;

	private final QuoteRepository quotes;

	private final BookingSpaces spaces;

	private final SpaceService spaceService;

	private final AvailabilityService availability;

	private final PricingService pricing;

	private final HoldExpiry expiry;

	private final AdvisoryLocks locks;

	private final BusinessAccess access;

	private final BookingNotices notices;

	private final BookingViews views;

	private final ReservationQueries queries;

	private final ActivityRecorder activity;

	private final ApplicationEventPublisher publisher;

	private final StockService stock;

	private final TransactionTemplate tx;

	private final Clock clock;

	FrontDeskService(ReservationRepository reservations, AllocationRepository allocations,
			ReservationEventRepository events, ReservationChangeRepository changes, ReservationItemRepository items,
			CheckInRepository checkIns, QuoteRepository quotes, BookingSpaces spaces, SpaceService spaceService,
			AvailabilityService availability, PricingService pricing, HoldExpiry expiry, AdvisoryLocks locks,
			BusinessAccess access, BookingNotices notices, BookingViews views, ReservationQueries queries,
			ActivityRecorder activity, ApplicationEventPublisher publisher, StockService stock,
			PlatformTransactionManager transactions, Clock clock) {
		this.stock = stock;
		this.reservations = reservations;
		this.allocations = allocations;
		this.events = events;
		this.changes = changes;
		this.items = items;
		this.checkIns = checkIns;
		this.quotes = quotes;
		this.spaces = spaces;
		this.spaceService = spaceService;
		this.availability = availability;
		this.pricing = pricing;
		this.expiry = expiry;
		this.locks = locks;
		this.access = access;
		this.notices = notices;
		this.views = views;
		this.queries = queries;
		this.activity = activity;
		this.publisher = publisher;
		this.tx = new TransactionTemplate(transactions);
		this.clock = clock;
	}

	/** Records one arrival. Opens 60 minutes before the start; a repeat returns the first check-in. */
	@Transactional
	public CheckInResult checkIn(UUID reservationId, String reference) {
		return checkIn(reservationId, reference, "desk");
	}

	/**
	 * Checks in from the QR code on the guest's booking page ({@code VENORA:<reference>}). The code only finds the
	 * booking; the same branch, state and time rules apply as at the desk.
	 */
	@Transactional
	public CheckInResult scan(UUID businessId, String code) {
		String reference = CheckInCodes.reference(code);
		Reservation r = reservations.findByBusinessIdAndReference(businessId, reference)
			.orElseThrow(() -> ApiException.notFound("Booking"));
		return checkIn(r.getId(), reference, "qr");
	}

	private CheckInResult checkIn(UUID reservationId, String reference, String method) {
		Reservation r = lock(reservationId);
		AccessContext ctx = access.require(r.getBusinessId(), Permissions.BOOKINGS_MANAGE, r.getBranchId());
		if (reference != null && !reference.isBlank() && !reference.strip().equalsIgnoreCase(r.getReference())) {
			throw ApiException.conflict("reference_mismatch", "That reference does not match this booking.");
		}
		Optional<CheckIn> existing = checkIns.findByReservationId(r.getId());
		if (existing.isPresent()) {
			return new CheckInResult(queries.view(r), existing.get().getInAt(), true);
		}
		Instant now = clock.instant();
		if (r.getState() == Reservation.State.HELD || r.getState() == Reservation.State.UNDER_REVIEW) {
			throw ApiException.conflict("not_confirmed", "Verify the deposit before checking this guest in.");
		}
		if (now.isBefore(r.getStartsAt().minus(CHECK_IN_OPENS))) {
			throw ApiException.conflict("check_in_not_open", "Check-in opens 60 minutes before the start time.");
		}
		if (!now.isBefore(r.getEndsAt())) {
			throw ApiException.conflict("booking_ended", "This booking's time has ended.");
		}
		String before = r.getState().value();
		r.checkIn();
		CheckIn checkIn = checkIns.save(new CheckIn(r.getBusinessId(), r.getId(), ctx.memberId(), now, method));
		events.save(new ReservationEvent(r, before, ctx.userId(), "staff",
				"qr".equals(method) ? "Checked in by QR code" : "Checked in at the desk", now));
		notices.announce(r, "booking.checked_in", Map.of());
		return new CheckInResult(queries.view(r), checkIn.getInAt(), false);
	}

	/** Closes a session. Any amount still due needs a recorded reason. */
	@Transactional
	public ReservationView complete(UUID reservationId, String unpaidReason) {
		Reservation r = lock(reservationId);
		AccessContext ctx = access.require(r.getBusinessId(), Permissions.BOOKINGS_MANAGE, r.getBranchId());
		long due = views.balance(r).balance();
		boolean noReason = unpaidReason == null || unpaidReason.isBlank();
		if (due > 0 && noReason) {
			throw ApiException.invalidField("unpaidReason", "Record why the remaining balance is unpaid.");
		}
		Instant now = clock.instant();
		String before = r.getState().value();
		r.complete();
		checkIns.findByReservationId(r.getId()).ifPresent(c -> c.checkOut(now));
		String reason = due > 0 ? "Completed with an unpaid balance: " + unpaidReason.strip() : "Completed";
		events.save(new ReservationEvent(r, before, ctx.userId(), "staff", reason, now));
		notices.announce(r, "booking.completed", Map.of("unpaid", Math.max(due, 0)));
		return queries.view(r);
	}

	/** After the grace period: the guest did not come. The deposit is kept; the rest of the time may be resold. */
	@Transactional
	public ReservationView noShow(UUID reservationId, String reason) {
		Reservation r = lock(reservationId);
		AccessContext ctx = access.require(r.getBusinessId(), Permissions.BOOKINGS_MANAGE, r.getBranchId());
		Quote quote = quotes.findById(r.getQuoteId()).orElseThrow();
		Instant now = clock.instant();
		if (now.isBefore(r.getStartsAt().plus(quote.termInt("graceMin"), ChronoUnit.MINUTES))) {
			throw ApiException.conflict("grace_period",
					"Wait until " + quote.termInt("graceMin") + " minutes after the start time.");
		}
		String before = r.getState().value();
		r.markNoShow();
		allocations.findByReservationIdAndReleasedAtIsNull(r.getId()).forEach(a -> a.release(now));
		events.save(new ReservationEvent(r, before, ctx.userId(), "staff",
				reason == null || reason.isBlank() ? "No-show" : reason.strip(), now));
		notices.announce(r, "booking.no_show", Map.of());
		return queries.view(r);
	}

	/** Staff cancellation. Inside the cutoff the deposit is kept as a fee unless a manager waives it. */
	@Transactional
	public CancelResult cancel(UUID reservationId, String reason, boolean waiveFee) {
		Reservation r = lock(reservationId);
		AccessContext ctx = access.require(r.getBusinessId(), Permissions.BOOKINGS_MANAGE, r.getBranchId());
		if (reason == null || reason.isBlank()) {
			throw ApiException.invalidField("reason", "Give a reason for canceling.");
		}
		if (waiveFee) {
			ctx.require(Permissions.BOOKINGS_OVERRIDE_POLICY);
		}
		Outcome out = cancel(r, reason.strip(), waiveFee, ctx.userId(), "staff");
		if (waiveFee && out.late()) {
			activity.record(r.getBusinessId(), "booking.fee_waived", "reservation", r.getId(), null,
					Map.of("reference", r.getReference()), reason.strip());
		}
		return new CancelResult(queries.view(r), out.fee(), out.refundDue());
	}

	/** The shared cancellation, for staff and for guests through their private link. */
	@Transactional(propagation = Propagation.MANDATORY)
	Outcome cancel(Reservation r, String reason, boolean waiveFee, UUID actorId, String source) {
		Instant now = clock.instant();
		Quote quote = quotes.findById(r.getQuoteId()).orElseThrow();
		boolean late = !now.isBefore(r.getStartsAt().minus(quote.termInt("cancelMin"), ChronoUnit.MINUTES));
		Balance b = views.balance(r);
		long fee = late && !waiveFee ? Math.min(r.getDeposit(), b.paid()) : 0;
		String before = r.getState().value();
		r.cancel();
		allocations.findByReservationIdAndReleasedAtIsNull(r.getId()).forEach(a -> a.release(now));
		stock.giveBack(r.getBusinessId(), r.getId());
		long charges = r.getTotal() + b.adjustments();
		Map<String, Object> after = new LinkedHashMap<>();
		after.put("state", "canceled");
		after.put("fee", fee);
		after.put("late", late);
		ReservationChange change = changes.save(new ReservationChange(r.getBusinessId(), r.getId(), null, actorId,
				null, "cancel", Map.of("state", before, "charges", charges), after, fee - charges, reason, now, now));
		if (charges != 0) {
			publisher.publishEvent(new BookingEvents.Adjusted(r.getBusinessId(), r.getId(), change.getId(),
					"cancellation", -charges, "Canceled: " + reason, actorId));
		}
		if (fee > 0) {
			publisher.publishEvent(new BookingEvents.Adjusted(r.getBusinessId(), r.getId(), change.getId(), "fee",
					fee, "Late cancellation: the deposit is kept", actorId));
		}
		long refundDue = Math.max(0, b.paid() - fee);
		events.save(new ReservationEvent(r, before, actorId, source, reason, now));
		publisher.publishEvent(new BookingEvents.Canceled(r.getBusinessId(), r.getId(), refundDue, reason, actorId));
		notices.announce(r, "booking.canceled", Map.of("reason", reason, "fee", fee, "refundDue", refundDue));
		return new Outcome(fee, refundDue, late);
	}

	/**
	 * Moves a booking to another time or space in the same branch. A price difference needs the guest's consent
	 * (409 {@code consent_required} with the difference), and inside the change cutoff only a manager may move it.
	 */
	public ReservationView move(UUID reservationId, MoveInput in) {
		return overlapSafe(() -> doMove(reservationId, in), () -> {
			Reservation r = reservations.findById(reservationId).orElseThrow();
			Ctx target = spaces.loadAsStaff(in.spaceId() == null ? r.getSpaceId() : in.spaceId());
			return availability.slotTaken(target, in.date(), Minutes(in.start()), duration(r, in.durationMin()));
		});
	}

	/** The move itself, inside the caller's transaction; series moves run several in one. */
	ReservationView doMove(UUID reservationId, MoveInput in) {
		return move(reservationId, in, null);
	}

	/**
	 * Makes the move a guest asked for, at the price of the quote they agreed to. If the booking changed since, so
	 * that the difference is no longer what they accepted, 409 {@code price_changed}.
	 */
	ReservationView applyProposal(ReservationChange proposal, MoveInput in) {
		return move(proposal.getReservationId(), in, proposal);
	}

	private ReservationView move(UUID reservationId, MoveInput in, ReservationChange proposal) {
		Reservation r = lock(reservationId);
		AccessContext ctx = access.require(r.getBusinessId(), Permissions.BOOKINGS_MANAGE, r.getBranchId());
		Quote quote = quotes.findById(r.getQuoteId()).orElseThrow();
		requireWithinCutoff(ctx, r, quote);
		if (!Reservation.State.OPEN.contains(r.getState())) {
			throw ApiException.conflict("invalid_state", "Only open bookings can be moved.");
		}
		if (in.date() == null || in.start() == null) {
			throw ApiException.invalidField("start", "Choose the new date and start time.");
		}
		UUID spaceId = in.spaceId() == null ? r.getSpaceId() : in.spaceId();
		Ctx target = spaces.loadAsStaff(spaceId);
		if (!target.businessId().equals(r.getBusinessId()) || !target.branch().id().equals(r.getBranchId())) {
			throw ApiException.invalidField("spaceId", "Choose a space in the same branch.");
		}
		int durationMin = duration(r, in.durationMin());
		PolicyView policy = availability.policyFor(target, in.date());
		Window w = availability.window(target, policy, in.date(), in.start(), durationMin);
		if (spaceId.equals(r.getSpaceId()) && w.startsAt().equals(r.getStartsAt()) && w.endsAt().equals(r.getEndsAt())) {
			throw ApiException.conflict("no_change", "Choose a different time or space.");
		}
		List<Allocation> current = allocations.findByReservationIdAndReleasedAtIsNull(r.getId());
		TreeSet<UUID> resources = new TreeSet<>();
		current.forEach(a -> resources.add(a.getResourceId()));
		resources.removeAll(spaceService.find(r.getSpaceId()).resourceIds());
		resources.addAll(target.space().resourceIds());
		TreeSet<UUID> locked = new TreeSet<>(resources);
		current.forEach(a -> locked.add(a.getResourceId()));
		locked.forEach(id -> locks.lock("resource", id));
		expiry.releaseLapsed(resources, w.startsAt(), w.blockedUntil());
		if (!availability.isFreeExcept(resources, w.startsAt(), w.blockedUntil(), r.getId())) {
			throw availability.slotTaken(target, in.date(), w.fromMinute(), durationMin);
		}
		long difference;
		if (proposal == null) {
			difference = pricing.price(spaceId, target.zone(), w.startsAt(), w.endsAt()).total() - rental(r);
			requireConsent(difference, in.consent());
		}
		else {
			difference = quotes.findById(proposal.getProposedQuoteId()).orElseThrow().getTotal() - rental(r);
			if (difference != proposal.getDifference()) {
				throw ApiException.conflict("price_changed",
						"The booking changed after the guest asked. Decline this request so the guest can ask again.");
			}
		}
		Map<String, Object> before = snapshot(r);
		Instant now = clock.instant();
		swap(r, current, resources, w.startsAt(), w.blockedUntil(), now);
		r.moveTo(spaceId, w.startsAt(), w.endsAt());
		record(r, ctx, "move", before, difference, in.reason(), "reprice", now, proposal);
		notices.announce(r, "booking.moved", Map.of("previousStartsAt", before.get("startsAt").toString(),
				"difference", difference));
		return queries.view(r);
	}

	/** Adds time after a confirmed or checked-in booking, if the space is free and open for it. */
	public ReservationView extend(UUID reservationId, ExtendInput in) {
		return overlapSafe(() -> doExtend(reservationId, in),
				() -> ApiException.conflict("extension_unavailable", "The time after this booking is taken."));
	}

	private ReservationView doExtend(UUID reservationId, ExtendInput in) {
		Reservation r = lock(reservationId);
		AccessContext ctx = access.require(r.getBusinessId(), Permissions.BOOKINGS_MANAGE, r.getBranchId());
		if (r.getState() != Reservation.State.CONFIRMED && r.getState() != Reservation.State.CHECKED_IN) {
			throw ApiException.conflict("invalid_state", "Only confirmed or checked-in bookings can be extended.");
		}
		Quote quote = quotes.findById(r.getQuoteId()).orElseThrow();
		int interval = quote.termInt("intervalMin");
		if (in.minutes() <= 0 || in.minutes() > MAX_EXTENSION_MIN || in.minutes() % interval != 0) {
			throw ApiException.invalidField("minutes",
					"Extend by up to " + MAX_EXTENSION_MIN + " minutes in steps of " + interval + ".");
		}
		Ctx target = spaces.loadAsStaff(r.getSpaceId());
		Instant newEnd = r.getEndsAt().plus(in.minutes(), ChronoUnit.MINUTES);
		availability.requireOpen(target, r.getStartsAt(), newEnd);
		Instant blockedUntil = newEnd.plus(quote.termInt("bufferMin"), ChronoUnit.MINUTES);
		List<Allocation> current = allocations.findByReservationIdAndReleasedAtIsNull(r.getId());
		TreeSet<UUID> resources = new TreeSet<>();
		current.forEach(a -> resources.add(a.getResourceId()));
		if (resources.isEmpty()) {
			resources.addAll(target.space().resourceIds());
		}
		resources.forEach(id -> locks.lock("resource", id));
		expiry.releaseLapsed(resources, r.getEndsAt(), blockedUntil);
		if (!availability.isFreeExcept(resources, r.getStartsAt(), blockedUntil, r.getId())) {
			throw ApiException.conflict("extension_unavailable", "The time after this booking is taken.");
		}
		long extra = pricing.price(r.getSpaceId(), target.zone(), r.getEndsAt(), newEnd).total();
		requireConsent(extra, in.consent());
		Map<String, Object> before = snapshot(r);
		Instant now = clock.instant();
		swap(r, current, resources, r.getStartsAt(), blockedUntil, now);
		r.moveTo(r.getSpaceId(), r.getStartsAt(), newEnd);
		record(r, ctx, "extend", before, extra, in.reason(), "extra_time", now);
		notices.announce(r, "booking.extended", Map.of("minutes", in.minutes(), "difference", extra));
		return queries.view(r);
	}

	/** A manager confirms a booking whose verified money is below the deposit, as a recorded exception. */
	@Transactional
	public ReservationView confirmException(UUID reservationId, String reason) {
		Reservation r = lock(reservationId);
		AccessContext ctx = access.require(r.getBusinessId(), Permissions.BOOKINGS_OVERRIDE_POLICY, r.getBranchId());
		if (reason == null || reason.isBlank()) {
			throw ApiException.invalidField("reason", "Record why this booking is confirmed without the full deposit.");
		}
		Instant now = clock.instant();
		String before = r.getState().value();
		long paid = views.balance(r).paid();
		r.confirm();
		publisher.publishEvent(new BookingEvents.Confirmed(r.getBusinessId(), r.getId()));
		events.save(new ReservationEvent(r, before, ctx.userId(), "staff", "Policy exception: " + reason.strip(), now));
		activity.record(r.getBusinessId(), "booking.policy_exception", "reservation", r.getId(),
				Map.of("state", before, "paid", paid, "deposit", r.getDeposit()), Map.of("state", "confirmed"),
				reason.strip());
		notices.announce(r, "booking.confirmed", Map.of());
		return queries.view(r);
	}

	/** Saves or clears the staff note. Never shown to guests. */
	@Transactional
	public ReservationView note(UUID reservationId, String note) {
		Reservation r = lock(reservationId);
		access.require(r.getBusinessId(), Permissions.BOOKINGS_MANAGE, r.getBranchId());
		String before = r.getStaffNote();
		r.note(note == null || note.isBlank() ? null : note.strip());
		activity.record(r.getBusinessId(), "booking.note_changed", "reservation", r.getId(),
				before == null ? null : Map.of("note", before),
				r.getStaffNote() == null ? null : Map.of("note", r.getStaffNote()), null);
		return queries.view(r);
	}

	/** The booking's state history, oldest first. */
	@Transactional(readOnly = true)
	public List<HistoryEntry> history(UUID reservationId) {
		Reservation r = reservations.findById(reservationId).orElseThrow(() -> ApiException.notFound("Booking"));
		access.requireRead(r.getBusinessId(), Permissions.CALENDAR_VIEW, r.getBranchId());
		List<HistoryEntry> entries = new ArrayList<>();
		events.findByReservationIdOrderByEventTime(r.getId())
			.forEach(e -> entries.add(new HistoryEntry(e.getEventTime(), "state", e.getOldState(), e.getNewState(),
					e.getSource(), e.getActorId(), e.getReason(), 0)));
		changes.findByReservationIdOrderByCreatedAt(r.getId()).forEach(c -> {
			boolean applied = "applied".equals(c.getState());
			boolean requested = c.getProposedQuoteId() != null;
			entries.add(new HistoryEntry(requested ? c.getConsentAt() : c.getDecidedAt(),
					requested ? "move_requested" : c.getKind(), null, null,
					requested ? "guest" : "staff", null, c.getReason(), c.getDifference()));
			if (requested && c.getDecidedAt() != null) {
				entries.add(new HistoryEntry(c.getDecidedAt(), applied ? "move" : "move_declined", null, null, "staff",
						null, applied ? "Guest's request approved" : c.getDecisionNote(), applied ? c.getDifference() : 0));
			}
		});
		entries.sort(java.util.Comparator.comparing(HistoryEntry::at));
		return entries;
	}

	private void swap(Reservation r, List<Allocation> current, TreeSet<UUID> resources, Instant from, Instant to,
			Instant now) {
		current.forEach(a -> a.release(now));
		allocations.flush();
		List<Allocation> fresh = new ArrayList<>();
		for (UUID resource : resources) {
			fresh.add(Allocation.forReservation(r, resource, from, to));
		}
		allocations.saveAllAndFlush(fresh);
	}

	private void record(Reservation r, AccessContext ctx, String kind, Map<String, Object> before, long difference,
			String reason, String adjustmentKind, Instant now) {
		record(r, ctx, kind, before, difference, reason, adjustmentKind, now, null);
	}

	private void record(Reservation r, AccessContext ctx, String kind, Map<String, Object> before, long difference,
			String reason, String adjustmentKind, Instant now, ReservationChange proposal) {
		String text = reason == null || reason.isBlank() ? null : reason.strip();
		ReservationChange change;
		if (proposal != null) {
			proposal.apply(ctx.memberId(), now);
			change = proposal;
		}
		else {
			change = changes.save(new ReservationChange(r.getBusinessId(), r.getId(), null, ctx.userId(),
					ctx.memberId(), kind, before, snapshot(r), difference, text, difference != 0 ? now : null, now));
		}
		if (difference != 0) {
			publisher.publishEvent(new BookingEvents.Adjusted(r.getBusinessId(), r.getId(), change.getId(),
					adjustmentKind, difference, (kind.equals("move") ? "Moved" : "Extended")
							+ (text == null ? "" : ": " + text), ctx.userId()));
		}
		events.save(new ReservationEvent(r, r.getState().value(), ctx.userId(), "staff",
				(kind.equals("move") ? "Moved" : "Extended") + (text == null ? "" : ": " + text), now));
		activity.record(r.getBusinessId(), "booking." + (kind.equals("move") ? "moved" : "extended"), "reservation",
				r.getId(), before, snapshot(r), text);
	}

	/** Rental charges now: the quoted rental lines plus earlier moves and extensions. */
	long rental(Reservation r) {
		long quoted = items.findByReservationIdOrderByCreatedAt(r.getId())
			.stream()
			.filter(i -> i.getKind() == ReservationItem.Kind.RENTAL)
			.mapToLong(ReservationItem::getAmount)
			.sum();
		long changed = changes.findByReservationIdOrderByCreatedAt(r.getId())
			.stream()
			.filter(c -> "applied".equals(c.getState()) && !"cancel".equals(c.getKind()))
			.mapToLong(ReservationChange::getDifference)
			.sum();
		return quoted + changed;
	}

	private void requireWithinCutoff(AccessContext ctx, Reservation r, Quote quote) {
		Instant cutoff = r.getStartsAt().minus(quote.termInt("cancelMin"), ChronoUnit.MINUTES);
		if (!clock.instant().isBefore(cutoff) && !ctx.has(Permissions.BOOKINGS_OVERRIDE_POLICY)) {
			throw ApiException.conflict("override_required",
					"This booking is inside the change cutoff. Ask a manager to move it.");
		}
	}

	private static void requireConsent(long difference, boolean consent) {
		if (difference != 0 && !consent) {
			throw new ApiException(HttpStatus.CONFLICT, "consent_required",
					"The price changes. Confirm the guest agreed to the revised price.",
					Map.of("difference", difference));
		}
	}

	static Map<String, Object> snapshot(Reservation r) {
		Map<String, Object> s = new LinkedHashMap<>();
		s.put("spaceId", r.getSpaceId().toString());
		s.put("startsAt", r.getStartsAt().toString());
		s.put("endsAt", r.getEndsAt().toString());
		s.put("state", r.getState().value());
		return s;
	}

	private static int duration(Reservation r, Integer requested) {
		return requested != null ? requested : (int) Duration.between(r.getStartsAt(), r.getEndsAt()).toMinutes();
	}

	private static int Minutes(LocalTime time) {
		return com.venora.api.venue.application.Minutes.of(time);
	}

	private Reservation lock(UUID reservationId) {
		return reservations.lockById(reservationId).orElseThrow(() -> ApiException.notFound("Booking"));
	}

	private <T> T overlapSafe(Supplier<T> work, Supplier<ApiException> onOverlap) {
		try {
			return tx.execute(status -> work.get());
		}
		catch (DataIntegrityViolationException ex) {
			if (!String.valueOf(ex.getMostSpecificCause().getMessage()).contains("allocations_no_overlap")) {
				throw ex;
			}
			throw tx.execute(status -> onOverlap.get());
		}
	}

	record Outcome(long fee, long refundDue, boolean late) {
	}

	public record MoveInput(UUID spaceId, LocalDate date, LocalTime start, Integer durationMin, boolean consent,
			String reason) {
	}

	public record ExtendInput(int minutes, boolean consent, String reason) {
	}

	public record CheckInResult(ReservationView booking, Instant checkedInAt, boolean alreadyCheckedIn) {
	}

	/** {@code refundDue} is verified money owed back; a refund record is opened for it. */
	public record CancelResult(ReservationView booking, long fee, long refundDue) {
	}

	public record HistoryEntry(Instant at, String kind, String fromState, String toState, String source, UUID actorId,
			String reason, long difference) {
	}

}
