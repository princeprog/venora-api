package com.venora.api.booking.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.application.AccessContext;
import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.booking.application.BookingViews.GuestBookingView;
import com.venora.api.booking.application.BookingViews.ReservationView;
import com.venora.api.booking.application.ReservationBalances.Balance;
import com.venora.api.booking.domain.BookingLink;
import com.venora.api.booking.domain.BookingLinkRepository;
import com.venora.api.booking.domain.Quote;
import com.venora.api.booking.domain.QuoteRepository;
import com.venora.api.booking.domain.Reservation;
import com.venora.api.booking.domain.ReservationChangeRepository;
import com.venora.api.booking.domain.ReservationRepository;
import com.venora.api.business.application.BranchService;
import com.venora.api.business.application.BranchService.BranchView;
import com.venora.api.business.application.BusinessService;
import com.venora.api.business.application.BusinessService.BusinessView;
import com.venora.api.customer.application.CustomerService;
import com.venora.api.customer.application.CustomerService.CustomerView;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.security.Tokens;
import com.venora.api.venue.application.SpaceService;
import com.venora.api.venue.application.SpaceService.SpaceView;

/** Reading bookings: staff lists scoped to their branches, and the guest's private link. */
@Service
public class ReservationQueries {

	private static final Duration MAX_RANGE = Duration.ofDays(62);

	private final ReservationRepository reservations;

	private final BookingLinkRepository links;

	private final QuoteRepository quotes;

	private final BookingViews views;

	private final CustomerService customers;

	private final SpaceService spaces;

	private final BranchService branches;

	private final BusinessService businesses;

	private final BusinessAccess access;

	private final ReservationChangeRepository changes;

	private final Clock clock;

	ReservationQueries(ReservationRepository reservations, BookingLinkRepository links, QuoteRepository quotes,
			BookingViews views, CustomerService customers, SpaceService spaces, BranchService branches,
			BusinessService businesses, BusinessAccess access, ReservationChangeRepository changes, Clock clock) {
		this.changes = changes;
		this.reservations = reservations;
		this.links = links;
		this.quotes = quotes;
		this.views = views;
		this.customers = customers;
		this.spaces = spaces;
		this.branches = branches;
		this.businesses = businesses;
		this.access = access;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public List<ReservationView> list(UUID businessId, UUID branchId, Instant from, Instant to, String state) {
		if (!to.isAfter(from) || Duration.between(from, to).compareTo(MAX_RANGE) > 0) {
			throw ApiException.invalidField("to", "Choose a range of up to 62 days.");
		}
		AccessContext ctx = branchId == null ? access.requireRead(businessId, Permissions.CALENDAR_VIEW)
				: access.requireRead(businessId, Permissions.CALENDAR_VIEW, branchId);
		Map<UUID, BranchView> visible = branches.all(businessId)
			.stream()
			.filter(b -> ctx.canAccessBranch(b.id()) && (branchId == null || b.id().equals(branchId)))
			.collect(Collectors.toMap(BranchView::id, b -> b));
		if (visible.isEmpty()) {
			return List.of();
		}
		List<Reservation> found = reservations.findInRange(businessId, visible.keySet(), from, to)
			.stream()
			.filter(r -> state == null || r.getState().value().equals(state))
			.toList();
		Map<UUID, CustomerView> people = customers.byIds(businessId,
				found.stream().map(Reservation::getCustomerId).collect(Collectors.toSet()));
		Map<UUID, SpaceView> spaceViews = spaces.findAll(found.stream().map(Reservation::getSpaceId).collect(Collectors.toSet()));
		Map<UUID, ReservationBalances.Balance> money = views.balances(found);
		return found.stream().map(r -> {
			BranchView b = visible.get(r.getBranchId());
			return views.staff(r, spaceViews.get(r.getSpaceId()).name(), b.name(), b.zone(), people.get(r.getCustomerId()),
					false, money.get(r.getId()));
		}).toList();
	}

	@Transactional(readOnly = true)
	public ReservationView get(UUID businessId, UUID reservationId) {
		Reservation r = reservations.findByIdAndBusinessId(reservationId, businessId)
			.orElseThrow(() -> ApiException.notFound("Booking"));
		access.requireRead(businessId, Permissions.CALENDAR_VIEW, r.getBranchId());
		BranchView b = branches.get(businessId, r.getBranchId());
		return views.staff(r, spaces.find(r.getSpaceId()).name(), b.name(), b.zone(),
				customers.get(businessId, r.getCustomerId()), true);
	}

	/** A staff view of a booking the caller already has access to. */
	ReservationView view(Reservation r) {
		BranchView b = branches.get(r.getBusinessId(), r.getBranchId());
		return views.staff(r, spaces.find(r.getSpaceId()).name(), b.name(), b.zone(),
				customers.get(r.getBusinessId(), r.getCustomerId()), true);
	}

	/** The guest's booking behind a private link. Unknown, revoked and expired links all look the same. */
	@Transactional(readOnly = true)
	public GuestBookingView byLink(String token) {
		BookingLink link = links.findByTokenDigest(Tokens.digest(token == null ? "" : token))
			.filter(l -> l.isUsable(clock.instant()))
			.orElseThrow(() -> ApiException.notFound("Booking"));
		Reservation r = reservations.findById(link.getReservationId()).orElseThrow();
		BusinessView business = businesses.get(r.getBusinessId());
		BranchView branch = branches.get(r.getBusinessId(), r.getBranchId());
		SpaceView space = spaces.find(r.getSpaceId());
		Quote quote = quotes.findById(r.getQuoteId()).orElseThrow();
		CustomerView guest = customers.get(r.getBusinessId(), r.getCustomerId());
		Balance b = views.balance(r);
		var start = r.getStartsAt().atZone(branch.zone());
		var end = r.getEndsAt().atZone(branch.zone());
		boolean held = r.getState() == Reservation.State.HELD;
		long dueNow = held ? Math.max(0, r.getDeposit() - b.paid()) : 0;
		@SuppressWarnings("unchecked")
		Map<String, Object> text = (Map<String, Object>) quote.getTerms().getOrDefault("terms", Map.of());
		return new GuestBookingView(r.getReference(), r.getState().value(), business.name(), business.slug(),
				branch.name(), branch.address(), branch.timeZone(), space.name(), start.toLocalDate(),
				start.toLocalTime(), QuoteService.endTime(start, end), r.getStartsAt(), r.getEndsAt(), guest.name(),
				views.items(r), r.getTotal(), r.getDeposit(), b.paid(), dueNow, b.balance(), r.getHoldUntil(),
				r.getReviewDue(), business.paymentInstructions(), quote.termInt("cancelMin"), text,
				held ? "pay_deposit" : Set.of(Reservation.State.UNDER_REVIEW).contains(r.getState()) ? "wait_for_review"
						: "none",
				r.getSeriesId() != null, laterInSeries(r).size(), CheckInCodes.of(r), pendingChange(r, branch.zone()));
	}

	/** The guest's open request to move this booking, if any. */
	private BookingViews.PendingChange pendingChange(Reservation r, java.time.ZoneId zone) {
		return changes.findFirstByReservationIdAndState(r.getId(), "proposed").map(c -> {
			Quote q = quotes.findById(c.getProposedQuoteId()).orElseThrow();
			var start = q.getStartsAt().atZone(zone);
			return new BookingViews.PendingChange(spaces.find(q.getSpaceId()).name(), start.toLocalDate(),
					start.toLocalTime(), QuoteService.endTime(start, q.getEndsAt().atZone(zone)), c.getDifference(),
					c.getConsentAt());
		}).orElse(null);
	}

	/**
	 * Later bookings of the same repeat booking and guest that a "this and future" change would touch: still held,
	 * under review or confirmed, and not started.
	 */
	List<Reservation> laterInSeries(Reservation r) {
		if (r.getSeriesId() == null) {
			return List.of();
		}
		Instant now = clock.instant();
		Set<Reservation.State> changeable = Set.of(Reservation.State.HELD, Reservation.State.UNDER_REVIEW,
				Reservation.State.CONFIRMED);
		return reservations.findBySeriesIdOrderByStartsAt(r.getSeriesId())
			.stream()
			.filter(o -> o.getStartsAt().isAfter(r.getStartsAt()) && o.getStartsAt().isAfter(now))
			.filter(o -> changeable.contains(o.getState()) && o.getCustomerId().equals(r.getCustomerId()))
			.toList();
	}

}
