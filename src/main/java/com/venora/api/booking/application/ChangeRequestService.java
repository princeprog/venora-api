package com.venora.api.booking.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.venora.api.access.application.AccessContext;
import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.booking.application.AvailabilityService.Window;
import com.venora.api.booking.application.BookingSpaces.Ctx;
import com.venora.api.booking.application.BookingViews.ReservationView;
import com.venora.api.booking.application.FrontDeskService.MoveInput;
import com.venora.api.booking.application.QuoteService.QuoteInput;
import com.venora.api.booking.application.QuoteService.QuoteView;
import com.venora.api.booking.domain.ContactCheck;
import com.venora.api.booking.domain.Quote;
import com.venora.api.booking.domain.QuoteRepository;
import com.venora.api.booking.domain.Reservation;
import com.venora.api.booking.domain.ReservationChange;
import com.venora.api.booking.domain.ReservationChangeRepository;
import com.venora.api.booking.domain.ReservationRepository;
import com.venora.api.customer.application.CustomerService;
import com.venora.api.customer.application.CustomerService.CustomerView;
import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.shared.error.ApiException;
import com.venora.api.venue.application.PricingService;

/**
 * A guest asks to move a confirmed booking through its private link, after proving the saved contact and accepting
 * the revised price. The original booking stays as it is until staff approve: the move then secures the new time
 * before releasing the old one, at the price the guest accepted. Staff may decline with a reason. Inside the change
 * cutoff only a manager can approve.
 */
@Service
public class ChangeRequestService {

	private final GuestChangeService guests;

	private final FrontDeskService desk;

	private final ReservationRepository reservations;

	private final ReservationChangeRepository changes;

	private final QuoteRepository quoteRows;

	private final QuoteService quotes;

	private final BookingSpaces spaces;

	private final AvailabilityService availability;

	private final PricingService pricing;

	private final ContactCheckService checks;

	private final CustomerService customers;

	private final BusinessAccess access;

	private final BookingNotices notices;

	private final ActivityRecorder activity;

	private final TransactionTemplate tx;

	private final Clock clock;

	ChangeRequestService(GuestChangeService guests, FrontDeskService desk, ReservationRepository reservations,
			ReservationChangeRepository changes, QuoteRepository quoteRows, QuoteService quotes, BookingSpaces spaces,
			AvailabilityService availability, PricingService pricing, ContactCheckService checks,
			CustomerService customers, BusinessAccess access, BookingNotices notices, ActivityRecorder activity,
			PlatformTransactionManager transactions, Clock clock) {
		this.guests = guests;
		this.desk = desk;
		this.reservations = reservations;
		this.changes = changes;
		this.quoteRows = quoteRows;
		this.quotes = quotes;
		this.spaces = spaces;
		this.availability = availability;
		this.pricing = pricing;
		this.checks = checks;
		this.customers = customers;
		this.access = access;
		this.notices = notices;
		this.activity = activity;
		this.tx = new TransactionTemplate(transactions);
		this.clock = clock;
	}

	// ----- Guest

	/** The revised price for another time, before the guest asks. 409 {@code slot_taken} with alternatives. */
	@Transactional(readOnly = true)
	public ChangePreview preview(String token, ChangeInput in) {
		Reservation r = guests.byLink(token);
		Target t = target(r, in);
		long current = desk.rental(r);
		long total = pricing.price(t.ctx().space().id(), t.ctx().zone(), t.window().startsAt(), t.window().endsAt())
			.total();
		return new ChangePreview(t.ctx().space().id(), t.ctx().space().name(), in.date(), in.start(),
				QuoteService.endTime(t.window().startsAt().atZone(t.ctx().zone()),
						t.window().endsAt().atZone(t.ctx().zone())),
				t.window().startsAt(), t.window().endsAt(), current, total, total - current, withinPolicy(r));
	}

	/**
	 * Asks for the move. A different price needs {@code consent} (409 {@code consent_required} with the
	 * difference). A newer request replaces an open one.
	 */
	@Transactional
	public ChangeRequestView request(String token, GuestChange in) {
		Reservation r = reservations.lockById(guests.byLink(token).getId()).orElseThrow();
		ContactCheck check = checks.requireUsable(in.contactCheckId(), r.getBusinessId(), ContactCheck.Purpose.CHANGE);
		if (!r.getCustomerId().equals(check.getCustomerId())) {
			throw ApiException.conflict("contact_not_verified", "Verify the contact saved on this booking.");
		}
		Target t = target(r, in.change());
		var start = t.window().startsAt().atZone(t.ctx().zone());
		QuoteView quote = quotes.create(t.ctx(), new QuoteInput(t.ctx().space().id(), start.toLocalDate(),
				start.toLocalTime(), t.durationMin(), List.of()), r.getId());
		long difference = quote.total() - desk.rental(r);
		if (difference != 0 && !in.consent()) {
			throw new ApiException(HttpStatus.CONFLICT, "consent_required",
					"The price changes. Accept the revised price to send the request.", Map.of("difference", difference));
		}
		Instant now = clock.instant();
		changes.findFirstByReservationIdAndState(r.getId(), "proposed").ifPresent(old -> {
			old.reject(null, "Replaced by a newer request", now);
			changes.flush();
		});
		Map<String, Object> after = new LinkedHashMap<>();
		after.put("spaceId", t.ctx().space().id().toString());
		after.put("startsAt", t.window().startsAt().toString());
		after.put("endsAt", t.window().endsAt().toString());
		String reason = in.reason() == null || in.reason().isBlank() ? null : in.reason().strip();
		ReservationChange proposal = changes.save(ReservationChange.proposal(r.getBusinessId(), r.getId(),
				quote.id(), FrontDeskService.snapshot(r), after, difference, reason, now));
		check.use(now);
		Map<String, Object> extra = new LinkedHashMap<>();
		extra.put("changeId", proposal.getId().toString());
		extra.put("requestedSpaceName", t.ctx().space().name());
		extra.put("requestedStartsAt", t.window().startsAt().toString());
		extra.put("requestedEndsAt", t.window().endsAt().toString());
		extra.put("difference", difference);
		notices.announce(r, "booking.change_requested", extra);
		return view(proposal, r, t.ctx().zone());
	}

	private Target target(Reservation r, ChangeInput in) {
		if (r.getState() != Reservation.State.CONFIRMED) {
			throw ApiException.conflict("invalid_state", "Only a confirmed booking can be changed.");
		}
		if (!clock.instant().isBefore(r.getStartsAt())) {
			throw ApiException.conflict("booking_started", "This booking has started.");
		}
		if (in == null || in.date() == null || in.start() == null) {
			throw ApiException.invalidField("start", "Choose the new date and start time.");
		}
		UUID spaceId = in.spaceId() == null ? r.getSpaceId() : in.spaceId();
		Ctx ctx = spaces.load(spaceId);
		if (!ctx.businessId().equals(r.getBusinessId()) || !ctx.branch().id().equals(r.getBranchId())) {
			throw ApiException.invalidField("spaceId", "Choose a space at the same branch.");
		}
		int minutes = in.durationMin() != null ? in.durationMin()
				: (int) Duration.between(r.getStartsAt(), r.getEndsAt()).toMinutes();
		Window w = availability.window(ctx, availability.policyFor(ctx, in.date()), in.date(), in.start(), minutes);
		if (spaceId.equals(r.getSpaceId()) && w.startsAt().equals(r.getStartsAt()) && w.endsAt().equals(r.getEndsAt())) {
			throw ApiException.conflict("no_change", "Choose a different time or space.");
		}
		if (!availability.isFreeExcept(ctx.space().resourceIds(), w.startsAt(), w.blockedUntil(), r.getId())) {
			throw availability.slotTaken(ctx, in.date(), w.fromMinute(), minutes);
		}
		return new Target(ctx, w, minutes);
	}

	/** Before the change cutoff (the cancellation notice of the saved terms), staff may approve it themselves. */
	private boolean withinPolicy(Reservation r) {
		return withinPolicy(r, quoteRows.findById(r.getQuoteId()).orElseThrow());
	}

	private boolean withinPolicy(Reservation r, Quote quote) {
		return clock.instant().isBefore(r.getStartsAt().minus(quote.termInt("cancelMin"), ChronoUnit.MINUTES));
	}

	// ----- Staff

	@Transactional(readOnly = true)
	public List<ChangeRequestView> list(UUID businessId, UUID branchId) {
		access.requireRead(businessId, Permissions.CALENDAR_VIEW, branchId);
		List<ReservationChange> proposed = changes.findProposed(businessId, branchId);
		Map<UUID, Reservation> bookings = reservations
			.findAllById(proposed.stream().map(ReservationChange::getReservationId).collect(Collectors.toSet()))
			.stream()
			.collect(Collectors.toMap(Reservation::getId, r -> r));
		return views(businessId, proposed, bookings);
	}

	/**
	 * Approves: the move is made now, at the accepted price. If the time was taken meanwhile, 409
	 * {@code slot_taken} and the booking stays as it was; decline the request so the guest can pick another time.
	 */
	public ReservationView approve(UUID businessId, UUID changeId) {
		return overlapSafe(() -> {
			ReservationChange c = changes.findByIdAndBusinessId(changeId, businessId)
				.orElseThrow(() -> ApiException.notFound("Change request"));
			if (!"proposed".equals(c.getState())) {
				throw ApiException.conflict("change_closed", "This change request was already " + c.getState() + ".");
			}
			Reservation r = reservations.findById(c.getReservationId()).orElseThrow();
			Quote q = quoteRows.findById(c.getProposedQuoteId()).orElseThrow();
			ZoneId zone = spaces.loadAsStaff(q.getSpaceId()).zone();
			var start = q.getStartsAt().atZone(zone);
			int minutes = (int) Duration.between(q.getStartsAt(), q.getEndsAt()).toMinutes();
			ReservationView moved = desk.applyProposal(c, new MoveInput(q.getSpaceId(), start.toLocalDate(),
					start.toLocalTime(), minutes, true, "Guest's request" + (c.getReason() == null ? "" : ": "
							+ c.getReason())));
			activity.record(businessId, "booking.change_approved", "reservation", r.getId(), c.getBefore(),
					c.getAfter(), c.getReason());
			return moved;
		}, () -> {
			ReservationChange c = changes.findByIdAndBusinessId(changeId, businessId).orElseThrow();
			Quote q = quoteRows.findById(c.getProposedQuoteId()).orElseThrow();
			Ctx ctx = spaces.loadAsStaff(q.getSpaceId());
			var start = q.getStartsAt().atZone(ctx.zone());
			return availability.slotTaken(ctx, start.toLocalDate(), start.getHour() * 60 + start.getMinute(),
					(int) Duration.between(q.getStartsAt(), q.getEndsAt()).toMinutes());
		});
	}

	@Transactional
	public ChangeRequestView decline(UUID businessId, UUID changeId, String reason) {
		ReservationChange c = changes.findByIdAndBusinessId(changeId, businessId)
			.orElseThrow(() -> ApiException.notFound("Change request"));
		Reservation r = reservations.lockById(c.getReservationId()).orElseThrow();
		AccessContext ctx = access.require(businessId, Permissions.BOOKINGS_MANAGE, r.getBranchId());
		if (reason == null || reason.isBlank()) {
			throw ApiException.invalidField("reason", "Tell the guest why.");
		}
		c.reject(ctx.memberId(), reason.strip(), clock.instant());
		notices.announce(r, "booking.change_declined", Map.of("reason", reason.strip(), "changeId",
				c.getId().toString()));
		activity.record(businessId, "booking.change_declined", "reservation", r.getId(), null, c.getAfter(),
				reason.strip());
		return view(c, r, spaces.loadAsStaff(r.getSpaceId()).zone());
	}

	private ChangeRequestView view(ReservationChange c, Reservation r, ZoneId zone) {
		return views(r.getBusinessId(), List.of(c), Map.of(r.getId(), r)).getFirst();
	}

	/**
	 * Views of several requests. Quotes and guests are read in one query each and each space once, so the staff
	 * list costs the same however many requests wait. Both spaces are in the booking's branch, so they share its zone.
	 */
	private List<ChangeRequestView> views(UUID businessId, List<ReservationChange> list,
			Map<UUID, Reservation> bookings) {
		if (list.isEmpty()) {
			return List.of();
		}
		Set<UUID> quoteIds = new HashSet<>();
		list.forEach(c -> quoteIds.add(c.getProposedQuoteId()));
		bookings.values().forEach(r -> quoteIds.add(r.getQuoteId()));
		Map<UUID, Quote> quotes = quoteRows.findAllById(quoteIds)
			.stream()
			.collect(Collectors.toMap(Quote::getId, q -> q));
		Map<UUID, CustomerView> guests = customers.byIds(businessId,
				bookings.values().stream().map(Reservation::getCustomerId).collect(Collectors.toSet()));
		Map<UUID, Ctx> places = new HashMap<>();
		return list.stream().map(c -> {
			Reservation r = bookings.get(c.getReservationId());
			Quote q = quotes.get(c.getProposedQuoteId());
			Ctx here = places.computeIfAbsent(r.getSpaceId(), spaces::loadAsStaff);
			Ctx there = places.computeIfAbsent(q.getSpaceId(), spaces::loadAsStaff);
			ZoneId zone = here.zone();
			var from = r.getStartsAt().atZone(zone);
			var to = q.getStartsAt().atZone(zone);
			CustomerView guest = guests.get(r.getCustomerId());
			return new ChangeRequestView(c.getId(), c.getState(), r.getId(), r.getReference(), r.getBranchId(),
					guest == null ? null : guest.name(), r.getSpaceId(), here.space().name(), from.toLocalDate(),
					from.toLocalTime(), QuoteService.endTime(from, r.getEndsAt().atZone(zone)), q.getSpaceId(),
					there.space().name(), to.toLocalDate(), to.toLocalTime(),
					QuoteService.endTime(to, q.getEndsAt().atZone(zone)), c.getDifference(), c.getReason(),
					c.getConsentAt(), withinPolicy(r, quotes.get(r.getQuoteId())), c.getDecisionNote(),
					c.getDecidedAt());
		}).toList();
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

	private record Target(Ctx ctx, Window window, int durationMin) {
	}

	/** The new time; {@code spaceId} and {@code durationMin} default to the booking's own. */
	public record ChangeInput(LocalDate date, LocalTime start, UUID spaceId, Integer durationMin) {
	}

	public record GuestChange(UUID contactCheckId, ChangeInput change, boolean consent, String reason) {
	}

	/** Amounts in centavos: the rental now, the rental at the new time, and what the guest would pay more or get back. */
	public record ChangePreview(UUID spaceId, String spaceName, LocalDate date, LocalTime start, LocalTime end,
			Instant startsAt, Instant endsAt, long currentRental, long newRental, long difference,
			boolean withinPolicy) {
	}

	/** {@code withinPolicy} is false inside the change cutoff, where only a manager may approve. */
	public record ChangeRequestView(UUID id, String state, UUID reservationId, String reference, UUID branchId,
			String guestName, UUID fromSpaceId, String fromSpaceName, LocalDate fromDate, LocalTime fromStart,
			LocalTime fromEnd, UUID toSpaceId, String toSpaceName, LocalDate toDate, LocalTime toStart,
			LocalTime toEnd, long difference, String reason, Instant requestedAt, boolean withinPolicy,
			String decisionNote, Instant decidedAt) {
	}

}
