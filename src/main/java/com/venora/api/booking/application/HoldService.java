package com.venora.api.booking.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.billing.application.SubscriptionService;
import com.venora.api.booking.application.BookingSpaces.Ctx;
import com.venora.api.booking.domain.Allocation;
import com.venora.api.booking.domain.AllocationRepository;
import com.venora.api.booking.domain.BookingLink;
import com.venora.api.booking.domain.BookingLinkRepository;
import com.venora.api.booking.domain.ContactCheck;
import com.venora.api.booking.domain.Quote;
import com.venora.api.booking.domain.QuoteLine;
import com.venora.api.booking.domain.QuoteLineRepository;
import com.venora.api.booking.domain.QuoteRepository;
import com.venora.api.booking.domain.Reservation;
import com.venora.api.booking.domain.ReservationEvent;
import com.venora.api.booking.domain.ReservationEventRepository;
import com.venora.api.booking.domain.ReservationItem;
import com.venora.api.booking.domain.ReservationItemRepository;
import com.venora.api.booking.domain.ReservationRepository;
import com.venora.api.config.VenoraProperties;
import com.venora.api.customer.application.Contacts;
import com.venora.api.customer.application.CustomerService;
import com.venora.api.customer.application.VoucherService;
import com.venora.api.customer.application.CustomerService.CustomerView;
import com.venora.api.platform.application.RequestKeys;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.persistence.AdvisoryLocks;
import com.venora.api.shared.security.CurrentUser;
import com.venora.api.shared.security.Tokens;
import com.venora.api.venue.application.ExtraService;
import com.venora.api.venue.application.ExtraService.ExtraView;
import com.venora.api.venue.application.StockService;

/**
 * Turns a quote into a hold. In one transaction: lock the resources in a stable order, release lapsed holds on them,
 * recheck hours, insert the reservation and one allocation per resource, then record the event and outbox message.
 * The exclusion constraint is the last guard; on any conflict everything rolls back and fresh alternatives are
 * returned. Guests (online) and staff (walk-in, phone) share this path.
 */
@Service
public class HoldService {

	static final Duration LINK_KEPT_AFTER_PLAY = Duration.ofDays(30);

	private final QuoteRepository quotes;

	private final QuoteLineRepository quoteLines;

	private final ReservationRepository reservations;

	private final ReservationItemRepository items;

	private final ReservationEventRepository events;

	private final AllocationRepository allocations;

	private final BookingLinkRepository links;

	private final BookingSpaces spaces;

	private final AvailabilityService availability;

	private final ContactCheckService checks;

	private final CustomerService customers;

	private final ExtraService extras;

	private final SubscriptionService subscriptions;

	private final BusinessAccess access;

	private final HoldExpiry expiry;

	private final References references;

	private final AdvisoryLocks locks;

	private final RequestKeys requestKeys;

	private final BookingNotices notices;

	private final VenoraProperties properties;

	private final StockService stock;

	private final VoucherService vouchers;

	private final TransactionTemplate tx;

	private final Clock clock;

	HoldService(QuoteRepository quotes, QuoteLineRepository quoteLines, ReservationRepository reservations,
			ReservationItemRepository items, ReservationEventRepository events, AllocationRepository allocations,
			BookingLinkRepository links, BookingSpaces spaces, AvailabilityService availability,
			ContactCheckService checks, CustomerService customers, ExtraService extras,
			SubscriptionService subscriptions, BusinessAccess access, HoldExpiry expiry, References references,
			AdvisoryLocks locks, RequestKeys requestKeys, BookingNotices notices, VenoraProperties properties,
			StockService stock, VoucherService vouchers, PlatformTransactionManager transactions, Clock clock) {
		this.stock = stock;
		this.vouchers = vouchers;
		this.quotes = quotes;
		this.quoteLines = quoteLines;
		this.reservations = reservations;
		this.items = items;
		this.events = events;
		this.allocations = allocations;
		this.links = links;
		this.spaces = spaces;
		this.availability = availability;
		this.checks = checks;
		this.customers = customers;
		this.extras = extras;
		this.subscriptions = subscriptions;
		this.access = access;
		this.expiry = expiry;
		this.references = references;
		this.locks = locks;
		this.requestKeys = requestKeys;
		this.notices = notices;
		this.properties = properties;
		this.tx = new TransactionTemplate(transactions);
		this.clock = clock;
	}

	/** A guest's hold after a verified contact check. Idempotent by request key. */
	public HoldResult holdOnline(OnlineHold in, String requestKey) {
		return run(in.quoteId(), () -> {
			Quote quote = quotes.findById(in.quoteId()).orElseThrow(() -> ApiException.notFound("Quote"));
			var key = new RequestKeys.Key(quote.getBusinessId(), CurrentUser.findId().orElse(null), "online", "hold",
					requestKey);
			return requestKeys.once(key, in, HoldResult.class, () -> {
				if (!in.acceptTerms()) {
					throw ApiException.invalidField("acceptTerms", "Accept the booking terms to continue.");
				}
				ContactCheck check = checks.requireUsable(in.contactCheckId(), quote.getBusinessId(),
						ContactCheck.Purpose.BOOKING);
				String email = check.getChannel() == ContactCheck.Channel.EMAIL ? check.getDestination() : null;
				String phone = check.getChannel() == ContactCheck.Channel.PHONE ? check.getDestination() : null;
				Claimed claimed = claim(new Claim(quote, Reservation.Source.ONLINE,
						new Guest(in.name(), email, phone, true), null, check.getId(), null, false));
				check.use(claimed.reservation().getCustomerId(), clock.instant());
				return result(claimed);
			});
		});
	}

	/** A walk-in or phone booking entered by staff with {@code bookings.manage} at the branch. */
	public HoldResult bookAtDesk(UUID businessId, DeskBooking in, String requestKey) {
		return run(in.quoteId(), () -> {
			Quote quote = quotes.findById(in.quoteId())
				.filter(q -> q.getBusinessId().equals(businessId))
				.orElseThrow(() -> ApiException.notFound("Quote"));
			access.require(businessId, Permissions.BOOKINGS_MANAGE, quote.getBranchId());
			var key = new RequestKeys.Key(businessId, CurrentUser.id(), "business:" + businessId, "desk-booking",
					requestKey);
			return requestKeys.once(key, in, HoldResult.class, () -> {
				Reservation.Source source = switch (in.source() == null ? "" : in.source()) {
					case "walk_in" -> Reservation.Source.WALK_IN;
					case "phone" -> Reservation.Source.PHONE;
					default -> throw ApiException.invalidField("source", "Choose walk_in or phone.");
				};
				Guest guest = new Guest(in.name(), Contacts.email(in.email(), "email"), Contacts.phone(in.phone(), "phone"),
						false);
				return result(claim(new Claim(quote, source, guest, CurrentUser.id(), null, in.staffNote(), true)));
			});
		});
	}

	/** The shared claim. Runs inside the caller's transaction. */
	@Transactional(propagation = Propagation.MANDATORY)
	public Claimed claim(Claim cmd) {
		Quote quote = cmd.quote();
		Instant now = clock.instant();
		if (quote.isExpired(now)) {
			throw ApiException.conflict("quote_expired", "This price has expired. Check the time again for a new quote.");
		}
		Ctx ctx = cmd.staff() ? spaces.loadAsStaff(quote.getSpaceId()) : spaces.load(quote.getSpaceId());
		subscriptions.requireNewWorkAllowed(ctx.businessId());
		availability.requireOpen(ctx, quote.getStartsAt(), quote.getEndsAt());
		Instant blockedUntil = quote.getEndsAt().plus(quote.termInt("bufferMin"), ChronoUnit.MINUTES);
		List<QuoteLine> lines = quoteLines.findByQuoteIdOrderBySortOrder(quote.getId());
		Map<UUID, ExtraView> chosen = chosenExtras(ctx, lines);
		List<UUID> resources = resourcesFor(ctx, chosen);
		if (resources.isEmpty()) {
			throw ApiException.conflict("space_not_bookable", "This space has no court section to reserve.");
		}
		resources.forEach(id -> locks.lock("resource", id));
		expiry.releaseLapsed(resources, quote.getStartsAt(), blockedUntil);
		if (!availability.isFree(resources, quote.getStartsAt(), blockedUntil)) {
			var start = quote.getStartsAt().atZone(ctx.zone());
			throw availability.slotTaken(ctx, start.toLocalDate(),
					start.getHour() * 60 + start.getMinute(),
					(int) Duration.between(quote.getStartsAt(), quote.getEndsAt()).toMinutes());
		}
		Guest g = cmd.guest();
		CustomerView customer = customers.findOrCreate(ctx.businessId(), g.name(), g.email(), g.phone(), g.verified());
		if (quote.getCustomerId() != null
				&& !customers.surviving(ctx.businessId(), quote.getCustomerId()).equals(customer.id())) {
			throw ApiException.conflict("quote_for_other_guest",
					"This price was made for another guest. Check the price again for this guest.");
		}
		Instant holdUntil = now.plus(quote.termInt("holdMin"), ChronoUnit.MINUTES);
		if (!cmd.staff() && holdUntil.isAfter(quote.getStartsAt()) && quote.getStartsAt().isAfter(now)) {
			holdUntil = quote.getStartsAt();
		}
		Reservation reservation = reservations.save(new Reservation(quote, customer.id(), cmd.createdBy(),
				references.next(), cmd.source(), now, holdUntil, cmd.staffNote()));
		// Flushed now: stock movements are written with SQL and point at these rows.
		List<ReservationItem> saved = items.saveAllAndFlush(
				lines.stream().map(l -> ReservationItem.from(l, reservation.getId())).toList());
		for (ReservationItem item : saved) {
			ExtraView extra = item.getServiceId() == null ? null : chosen.get(item.getServiceId());
			if (extra != null && "consumable".equals(extra.kind())) {
				stock.take(ctx.businessId(), extra.id(), item.getQuantity().intValueExact(), reservation.getId(),
						item.getId());
			}
		}
		List<Allocation> claimed = new ArrayList<>();
		for (UUID resource : resources) {
			claimed.add(Allocation.forReservation(reservation, resource, quote.getStartsAt(), blockedUntil));
		}
		allocations.saveAllAndFlush(claimed);
		if (quote.getVoucherId() != null) {
			vouchers.redeem(ctx.businessId(), quote.getVoucherId(), customer.id(), reservation.getId(),
					quote.voucherDiscount());
			if (reservation.getState() == Reservation.State.CONFIRMED) {
				vouchers.markUsed(reservation.getId());
			}
		}
		events.save(new ReservationEvent(reservation, null, cmd.createdBy(), cmd.staff() ? "staff" : "guest", null, now));
		String token = Tokens.newToken();
		links.save(new BookingLink(ctx.businessId(), reservation.getId(), cmd.checkId(), Tokens.digest(token),
				reservation.getEndsAt().plus(LINK_KEPT_AFTER_PLAY)));
		// The guest's private link goes to the message channel only; the link table keeps just its digest.
		notices.announce(reservation, "booking." + reservation.getState().value(),
				Map.of("link", linkUrl(reservation, token)));
		return new Claimed(reservation, token, ctx);
	}

	private Map<UUID, ExtraView> chosenExtras(Ctx ctx, List<QuoteLine> lines) {
		List<UUID> serviceIds = lines.stream().map(QuoteLine::getServiceId).filter(java.util.Objects::nonNull).toList();
		return serviceIds.isEmpty() ? Map.of() : extras.findAll(ctx.businessId(), serviceIds);
	}

	/** The space's sections plus equipment and staff of reusable extras; consumables draw down stock instead. */
	private static List<UUID> resourcesFor(Ctx ctx, Map<UUID, ExtraView> chosen) {
		TreeSet<UUID> ids = new TreeSet<>(ctx.space().resourceIds());
		for (ExtraView extra : chosen.values()) {
			if (!"consumable".equals(extra.kind())) {
				ids.addAll(extra.resourceIds());
			}
		}
		return List.copyOf(ids);
	}

	private String linkUrl(Reservation r, String token) {
		String base = properties.web().baseUrl();
		return r.getState() == Reservation.State.HELD ? base + "/checkout/" + token : base + "/booking/" + token;
	}

	HoldResult result(Claimed c) {
		Reservation r = c.reservation();
		boolean pay = r.getState() == Reservation.State.HELD;
		var start = r.getStartsAt().atZone(c.ctx().zone());
		var end = r.getEndsAt().atZone(c.ctx().zone());
		String base = properties.web().baseUrl();
		return new HoldResult(r.getId(), r.getReference(), r.getState().value(), r.getSpaceId(), c.ctx().space().name(),
				start.toLocalDate(), start.toLocalTime(), QuoteService.endTime(start, end), r.getStartsAt(), r.getEndsAt(), r.getTotal(),
				r.getDeposit(), pay ? r.getDeposit() : 0, r.getHoldUntil(), pay ? "pay_deposit" : "none", c.token(),
				base + "/checkout/" + c.token(), base + "/booking/" + c.token());
	}

	/** Runs a claim in its own transaction and turns a late overlap into a clean 409 with alternatives. */
	private HoldResult run(UUID quoteId, Supplier<HoldResult> work) {
		try {
			return tx.execute(status -> work.get());
		}
		catch (DataIntegrityViolationException ex) {
			if (!String.valueOf(ex.getMostSpecificCause().getMessage()).contains("allocations_no_overlap")) {
				throw ex;
			}
			throw tx.execute(status -> {
				Quote quote = quotes.findById(quoteId).orElseThrow();
				Ctx ctx = spaces.loadAsStaff(quote.getSpaceId());
				var start = quote.getStartsAt().atZone(ctx.zone());
				LocalDate date = start.toLocalDate();
				return availability.slotTaken(ctx, date, start.getHour() * 60 + start.getMinute(),
						(int) Duration.between(quote.getStartsAt(), quote.getEndsAt()).toMinutes());
			});
		}
	}

	public record Guest(String name, String email, String phone, boolean verified) {
	}

	public record Claim(Quote quote, Reservation.Source source, Guest guest, UUID createdBy, UUID checkId,
			String staffNote, boolean staff) {
	}

	public record Claimed(Reservation reservation, String token, Ctx ctx) {
	}

	public record OnlineHold(UUID quoteId, UUID contactCheckId, String name, boolean acceptTerms) {
	}

	public record DeskBooking(UUID quoteId, String source, String name, String email, String phone,
			String staffNote) {
	}

	/**
	 * What the guest or desk sees after a hold. {@code linkToken} opens the guest's private pages. The link table
	 * stores only its digest; the 24-hour replay record for the request key keeps this result so a retry gets it.
	 */
	public record HoldResult(UUID reservationId, String reference, String state, UUID spaceId, String spaceName,
			LocalDate date, java.time.LocalTime start, java.time.LocalTime end, Instant startsAt, Instant endsAt,
			long total, long deposit, long amountDueNow, Instant holdUntil, String nextAction, String linkToken,
			String checkoutUrl, String bookingUrl) {
	}

}
