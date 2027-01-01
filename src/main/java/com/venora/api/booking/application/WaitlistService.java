package com.venora.api.booking.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.venora.api.access.application.AccessContext;
import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.billing.application.PlanLimits;
import com.venora.api.billing.application.SubscriptionService;
import com.venora.api.booking.application.AvailabilityService.Window;
import com.venora.api.booking.application.BookingSpaces.Ctx;
import com.venora.api.booking.application.HoldService.Claim;
import com.venora.api.booking.application.HoldService.Claimed;
import com.venora.api.booking.application.HoldService.Guest;
import com.venora.api.booking.application.HoldService.HoldResult;
import com.venora.api.booking.application.QuoteService.QuoteInput;
import com.venora.api.booking.application.QuoteService.QuoteView;
import com.venora.api.booking.domain.Allocation;
import com.venora.api.booking.domain.AllocationRepository;
import com.venora.api.booking.domain.ContactCheck;
import com.venora.api.booking.domain.QuoteRepository;
import com.venora.api.booking.domain.Reservation;
import com.venora.api.booking.domain.WaitlistEntry;
import com.venora.api.booking.domain.WaitlistEntryRepository;
import com.venora.api.booking.domain.WaitlistOffer;
import com.venora.api.booking.domain.WaitlistOfferRepository;
import com.venora.api.config.VenoraProperties;
import com.venora.api.customer.application.Contacts;
import com.venora.api.customer.application.CustomerService;
import com.venora.api.customer.application.CustomerService.CustomerView;
import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.platform.application.RequestKeys;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.money.Money;
import com.venora.api.shared.persistence.AdvisoryLocks;
import com.venora.api.shared.security.CurrentUser;
import com.venora.api.shared.security.Tokens;
import com.venora.api.venue.application.PolicyService.PolicyView;
import com.venora.api.venue.application.PricingService;

/**
 * The waiting list (Professional plan and up). A guest waits for one taken time. When it opens, the oldest waiting
 * request gets one exclusive offer for 10 minutes, capped at the booking cutoff; the offer's allocations block the
 * time meanwhile, so two guests never hold a live offer for the same resource and time. Accepting turns the offer
 * into a payment hold in one transaction, without releasing the time in between. A declined or expired offer closes
 * that request and passes the time to the next one.
 */
@Service
public class WaitlistService {

	static final Duration OFFER_FOR = Duration.ofMinutes(10);

	/** An offer that would last less than this is not sent. */
	static final Duration SHORTEST_OFFER = Duration.ofMinutes(2);

	private static final int BATCH = 200;

	private final WaitlistEntryRepository entries;

	private final WaitlistOfferRepository offers;

	private final AllocationRepository allocations;

	private final QuoteRepository quoteRows;

	private final BookingSpaces spaces;

	private final AvailabilityService availability;

	private final QuoteService quotes;

	private final HoldService holds;

	private final HoldExpiry expiry;

	private final ContactCheckService checks;

	private final CustomerService customers;

	private final PricingService pricing;

	private final SubscriptionService subscriptions;

	private final BusinessAccess access;

	private final AdvisoryLocks locks;

	private final RequestKeys requestKeys;

	private final BookingNotices notices;

	private final ActivityRecorder activity;

	private final VenoraProperties properties;

	private final TransactionTemplate tx;

	private final Clock clock;

	WaitlistService(WaitlistEntryRepository entries, WaitlistOfferRepository offers, AllocationRepository allocations,
			QuoteRepository quoteRows, BookingSpaces spaces, AvailabilityService availability, QuoteService quotes,
			HoldService holds, HoldExpiry expiry, ContactCheckService checks, CustomerService customers,
			PricingService pricing, SubscriptionService subscriptions, BusinessAccess access, AdvisoryLocks locks,
			RequestKeys requestKeys, BookingNotices notices, ActivityRecorder activity, VenoraProperties properties,
			PlatformTransactionManager transactions, Clock clock) {
		this.entries = entries;
		this.offers = offers;
		this.allocations = allocations;
		this.quoteRows = quoteRows;
		this.spaces = spaces;
		this.availability = availability;
		this.quotes = quotes;
		this.holds = holds;
		this.expiry = expiry;
		this.checks = checks;
		this.customers = customers;
		this.pricing = pricing;
		this.subscriptions = subscriptions;
		this.access = access;
		this.locks = locks;
		this.requestKeys = requestKeys;
		this.notices = notices;
		this.activity = activity;
		this.properties = properties;
		this.tx = new TransactionTemplate(transactions);
		this.clock = clock;
	}

	// ----- Joining

	/** A guest joins after verifying an email or phone. Only for a time that is taken now. */
	@Transactional
	public Joined join(GuestJoin in) {
		Ctx ctx = spaces.load(in.spaceId());
		requireWaitlist(ctx.businessId());
		Window w = takenWindow(ctx, in.date(), in.start(), in.durationMin());
		ContactCheck check = checks.requireUsable(in.contactCheckId(), ctx.businessId(), ContactCheck.Purpose.BOOKING);
		String email = check.getChannel() == ContactCheck.Channel.EMAIL ? check.getDestination() : null;
		String phone = check.getChannel() == ContactCheck.Channel.PHONE ? check.getDestination() : null;
		CustomerView customer = customers.findOrCreate(ctx.businessId(), in.name(), email, phone, true);
		check.use(customer.id(), clock.instant());
		return add(ctx, w, customer, null, in.note());
	}

	/** Staff add a guest who asked by phone or at the desk. The guest answers the offer through their own link. */
	@Transactional
	public Joined addAtDesk(UUID businessId, DeskJoin in) {
		Ctx ctx = spaces.loadAsStaff(in.spaceId());
		if (!ctx.businessId().equals(businessId)) {
			throw ApiException.notFound("Space");
		}
		AccessContext staff = access.require(businessId, Permissions.BOOKINGS_MANAGE, ctx.branch().id());
		if (!ctx.publiclyListed()) {
			throw ApiException.conflict("space_not_listed",
					"Publish this space first: the guest accepts an offer from the public booking page.");
		}
		requireWaitlist(businessId);
		Window w = takenWindow(ctx, in.date(), in.start(), in.durationMin());
		CustomerView customer = customers.findOrCreate(businessId, in.name(), Contacts.email(in.email(), "email"),
				Contacts.phone(in.phone(), "phone"), false);
		Joined joined = add(ctx, w, customer, staff.userId(), in.note());
		activity.record(businessId, "waitlist.added", "waitlist_entry", joined.entry().id(), null,
				Map.of("spaceId", ctx.space().id().toString(), "startsAt", w.startsAt().toString()), null);
		return joined;
	}

	private Window takenWindow(Ctx ctx, LocalDate date, LocalTime start, int durationMin) {
		if (date == null || start == null) {
			throw ApiException.invalidField("start", "Choose the date and start time.");
		}
		PolicyView policy = availability.policyFor(ctx, date);
		Window w = availability.window(ctx, policy, date, start, durationMin);
		if (availability.isFree(ctx.space().resourceIds(), w.startsAt(), w.blockedUntil())) {
			throw ApiException.conflict("slot_available", "That time is free. Book it now instead of waiting.");
		}
		return w;
	}

	private Joined add(Ctx ctx, Window w, CustomerView customer, UUID createdBy, String note) {
		locks.lock("waitlist-customer", customer.id());
		if (entries.existsOpen(ctx.space().id(), customer.id(), w.startsAt(), w.endsAt())) {
			throw ApiException.conflict("already_waiting", "This guest is already waiting for that time.");
		}
		Map<String, Object> needs = new LinkedHashMap<>();
		needs.put("durationMin", w.toMinute() - w.fromMinute());
		if (note != null && !note.isBlank()) {
			needs.put("note", note.strip());
		}
		String token = Tokens.newToken();
		WaitlistEntry entry = entries.saveAndFlush(new WaitlistEntry(ctx.businessId(), ctx.branch().id(),
				ctx.space().id(), customer.id(), createdBy, w.startsAt(), w.endsAt(), clock.instant(), needs,
				Tokens.digest(token)));
		String url = properties.web().baseUrl() + "/waitlist/" + token;
		notices.announce(entry, "waitlist.joined", Map.of("link", url));
		return new Joined(guestView(entry, ctx), token, url);
	}

	// ----- The guest's own pages

	@Transactional(readOnly = true)
	public GuestEntryView entry(String token) {
		WaitlistEntry e = byToken(token);
		return guestView(e, spaces.loadAsStaff(e.getSpaceId()));
	}

	/** The guest leaves. A live offer is withdrawn and passes to the next person. */
	@Transactional
	public GuestEntryView leave(String token) {
		WaitlistEntry e = entries.lockById(byToken(token).getId()).orElseThrow();
		close(e, "Left the waiting list", clock.instant());
		return guestView(e, spaces.loadAsStaff(e.getSpaceId()));
	}

	@Transactional(readOnly = true)
	public OfferView offer(String token) {
		WaitlistOffer o = offers.findByTokenDigest(Tokens.digest(token))
			.orElseThrow(() -> ApiException.notFound("Offer"));
		WaitlistEntry e = entries.findById(o.getEntryId()).orElseThrow();
		return offerView(o, e, spaces.loadAsStaff(e.getSpaceId()));
	}

	/**
	 * Accepts a live offer: in one transaction the offer's allocations are released and the same time is claimed
	 * as a payment hold through the shared booking path. Idempotent by request key.
	 */
	public HoldResult accept(String token, boolean acceptTerms, String requestKey) {
		return overlapSafe(() -> {
			String digest = Tokens.digest(token);
			WaitlistOffer found = offers.findByTokenDigest(digest).orElseThrow(() -> ApiException.notFound("Offer"));
			var key = new RequestKeys.Key(found.getBusinessId(), CurrentUser.findId().orElse(null),
					"waitlist-offer:" + found.getId(), "accept", requestKey);
			return requestKeys.once(key, Map.of("acceptTerms", acceptTerms), HoldResult.class, () -> {
				if (!acceptTerms) {
					throw ApiException.invalidField("acceptTerms", "Accept the booking terms to continue.");
				}
				WaitlistOffer o = offers.lockByTokenDigest(digest).orElseThrow();
				Instant now = clock.instant();
				requireLive(o, now);
				WaitlistEntry e = entries.lockById(o.getEntryId()).orElseThrow();
				Ctx ctx = spaces.load(e.getSpaceId());
				List<Allocation> held = allocations.findByOfferIdAndReleasedAtIsNull(o.getId());
				new TreeSet<>(held.stream().map(Allocation::getResourceId).toList())
					.forEach(id -> locks.lock("resource", id));
				held.forEach(a -> a.release(now));
				allocations.flush();
				var start = e.getStartsAt().atZone(ctx.zone());
				int minutes = (int) Duration.between(e.getStartsAt(), e.getEndsAt()).toMinutes();
				QuoteView quote = quotes.create(ctx,
						new QuoteInput(e.getSpaceId(), start.toLocalDate(), start.toLocalTime(), minutes, List.of()));
				CustomerView c = customers.get(e.getBusinessId(), e.getCustomerId());
				Claimed claimed = holds.claim(new Claim(quoteRows.findById(quote.id()).orElseThrow(),
						Reservation.Source.WAITLIST, new Guest(c.name(), c.email(), c.phone(), c.verifiedAt() != null),
						null, null, null, false));
				o.accept(claimed.reservation().getId(), now);
				e.booked(now);
				notices.announce(e, "waitlist.booked", Map.of("reservationId", claimed.reservation().getId().toString()));
				return holds.result(claimed);
			});
		});
	}

	/** Declines a live offer; the time passes to the next request at once. */
	@Transactional
	public OfferView decline(String token) {
		WaitlistOffer o = offers.lockByTokenDigest(Tokens.digest(token))
			.orElseThrow(() -> ApiException.notFound("Offer"));
		Instant now = clock.instant();
		requireLive(o, now);
		WaitlistEntry e = entries.lockById(o.getEntryId()).orElseThrow();
		o.decline(now);
		release(o, now);
		e.lapse(now, "Declined the offer");
		notices.announce(e, "waitlist.closed", Map.of());
		matchBranch(e.getBranchId(), now);
		return offerView(o, e, spaces.loadAsStaff(e.getSpaceId()));
	}

	private static void requireLive(WaitlistOffer o, Instant now) {
		if (o.getState() != WaitlistOffer.State.OFFERED) {
			throw ApiException.conflict("offer_closed", "This offer was already " + o.getState().value() + ".");
		}
		if (!now.isBefore(o.getExpiresAt())) {
			throw ApiException.conflict("offer_expired", "This offer ran out and passed to the next guest.");
		}
	}

	// ----- Staff

	@Transactional(readOnly = true)
	public List<StaffEntryView> list(UUID businessId, UUID branchId, boolean includeClosed) {
		AccessContext ctx = access.requireRead(businessId, Permissions.CALENDAR_VIEW, branchId);
		ctx.requireBranch(branchId);
		Instant now = clock.instant();
		Set<WaitlistEntry.State> states = includeClosed ? Set.of(WaitlistEntry.State.values())
				: Set.of(WaitlistEntry.State.WAITING, WaitlistEntry.State.OFFERED);
		List<WaitlistEntry> found = entries.findForStaff(businessId, List.of(branchId), states,
				includeClosed ? now.minus(30, ChronoUnit.DAYS) : now, now.plus(400, ChronoUnit.DAYS));
		Map<UUID, CustomerView> people = customers.byIds(businessId,
				found.stream().map(WaitlistEntry::getCustomerId).collect(Collectors.toSet()));
		Map<UUID, WaitlistOffer> live = new HashMap<>();
		if (!found.isEmpty()) {
			offers.findByEntryIdIn(found.stream().map(WaitlistEntry::getId).toList())
				.stream()
				.filter(o -> o.getState() == WaitlistOffer.State.OFFERED)
				.forEach(o -> live.put(o.getEntryId(), o));
		}
		Map<UUID, Ctx> ctxs = new HashMap<>();
		return found.stream().map(e -> {
			Ctx space = ctxs.computeIfAbsent(e.getSpaceId(), spaces::loadAsStaff);
			CustomerView c = people.get(e.getCustomerId());
			WaitlistOffer o = live.get(e.getId());
			var start = e.getStartsAt().atZone(space.zone());
			var end = e.getEndsAt().atZone(space.zone());
			return new StaffEntryView(e.getId(), e.getState().value(), e.getSpaceId(), space.space().name(),
					start.toLocalDate(), start.toLocalTime(), QuoteService.endTime(start, end), e.getStartsAt(),
					e.getEndsAt(), e.getQueuedAt(), e.isOpen() ? position(e) : null,
					new BookingViews.CustomerSummary(c.id(), c.name(), c.email(), c.phone(), c.verifiedAt() != null),
					(String) e.getNeeds().get("note"), e.getCreatedBy() == null ? "guest" : "staff",
					o == null ? null : o.getExpiresAt(), e.getClosedAt(), e.getCloseReason());
		}).sorted(Comparator.comparing(StaffEntryView::startsAt).thenComparing(StaffEntryView::queuedAt)).toList();
	}

	@Transactional
	public void cancel(UUID businessId, UUID entryId, String reason) {
		WaitlistEntry found = entries.findByIdAndBusinessId(entryId, businessId)
			.orElseThrow(() -> ApiException.notFound("Waiting-list request"));
		access.require(businessId, Permissions.BOOKINGS_MANAGE, found.getBranchId());
		if (reason == null || reason.isBlank()) {
			throw ApiException.invalidField("reason", "Give a reason.");
		}
		WaitlistEntry e = entries.lockById(entryId).orElseThrow();
		Map<String, Object> before = Map.of("state", e.getState().value());
		close(e, reason.strip(), clock.instant());
		activity.record(businessId, "waitlist.canceled", "waitlist_entry", e.getId(), before,
				Map.of("state", e.getState().value()), reason.strip());
	}

	private void close(WaitlistEntry e, String reason, Instant now) {
		Optional<WaitlistOffer> live = offers.findLive(e.getId());
		e.cancel(now, reason);
		if (live.isPresent()) {
			live.get().withdraw(now);
			release(live.get(), now);
			matchBranch(e.getBranchId(), now);
		}
		notices.announce(e, "waitlist.closed", Map.of());
	}

	// ----- Matching and expiry

	@Scheduled(fixedDelayString = "PT20S", initialDelayString = "PT17S")
	public void run() {
		expireOffers();
		offerOpenings();
	}

	/** Offers past their deadline expire; their requests close and the time passes to the next one. */
	@Transactional
	public int expireOffers() {
		Instant now = clock.instant();
		List<WaitlistOffer> due = offers.lockDue(now, 100);
		Set<UUID> branches = new TreeSet<>();
		for (WaitlistOffer o : due) {
			WaitlistEntry e = entries.lockById(o.getEntryId()).orElseThrow();
			o.expire(now);
			release(o, now);
			e.lapse(now, "The offer ran out");
			notices.announce(e, "waitlist.closed", Map.of());
			branches.add(e.getBranchId());
		}
		allocations.flush();
		branches.forEach(b -> matchBranch(b, now));
		return due.size();
	}

	/**
	 * Checks every branch with someone waiting. Catches openings that no event announced, and closes requests whose
	 * time started without opening up.
	 */
	@Transactional
	public int offerOpenings() {
		Instant now = clock.instant();
		entries.lapsePassed(now);
		int made = 0;
		for (UUID branchId : entries.branchesWithWaiting(now)) {
			made += matchBranch(branchId, now);
		}
		return made;
	}

	/** Called after a booking in the branch was canceled, expired or moved, or a closure ended. */
	@Transactional
	public int offerOpenings(UUID branchId) {
		return matchBranch(branchId, clock.instant());
	}

	/**
	 * Offers open times to waiting requests of one branch, oldest first. Never throws for ordinary data, because it
	 * also runs inside the outbox dispatcher's transaction. Resources are locked in one sorted pass, the same order a
	 * claim uses, so matching and booking cannot deadlock.
	 */
	private int matchBranch(UUID branchId, Instant now) {
		List<WaitlistEntry> waiting = entries.lockWaiting(branchId, BATCH);
		Map<UUID, Boolean> allowed = new HashMap<>();
		Map<UUID, Optional<Ctx>> ctxs = new HashMap<>();
		List<Candidate> candidates = new ArrayList<>();
		for (WaitlistEntry e : waiting) {
			if (!e.getStartsAt().isAfter(now)) {
				e.lapse(now, "The time passed before it opened");
				continue;
			}
			Optional<Ctx> found = ctxs.computeIfAbsent(e.getSpaceId(), spaces::findListed);
			if (found.isEmpty() || !allowed.computeIfAbsent(e.getBusinessId(), this::waitlistAllowed)) {
				continue;
			}
			Ctx ctx = found.get();
			LocalDate date = e.getStartsAt().atZone(ctx.zone()).toLocalDate();
			Optional<PolicyView> policy = availability.policyOn(ctx, date);
			if (policy.isEmpty()) {
				continue;
			}
			Instant cutoff = e.getStartsAt().minus(policy.get().noticeMin(), ChronoUnit.MINUTES);
			Instant expiresAt = min(now.plus(OFFER_FOR), cutoff);
			if (Duration.between(now, expiresAt).compareTo(SHORTEST_OFFER) < 0) {
				if (!now.isBefore(cutoff)) {
					e.lapse(now, "Too close to the start to offer");
				}
				continue;
			}
			Instant blockedUntil = e.getEndsAt().plus(policy.get().bufferMin(), ChronoUnit.MINUTES);
			List<UUID> resources = List.copyOf(new TreeSet<>(ctx.space().resourceIds()));
			if (resources.isEmpty() || !availability.isOpen(ctx, e.getStartsAt(), e.getEndsAt())
					|| !availability.isFree(resources, e.getStartsAt(), blockedUntil)) {
				continue;
			}
			candidates.add(new Candidate(e, ctx, resources, blockedUntil, expiresAt));
		}
		if (candidates.isEmpty()) {
			return 0;
		}
		new TreeSet<>(candidates.stream().flatMap(c -> c.resources().stream()).toList())
			.forEach(id -> locks.lock("resource", id));
		int made = 0;
		for (Candidate c : candidates) {
			WaitlistEntry e = c.entry();
			expiry.releaseLapsed(c.resources(), e.getStartsAt(), c.blockedUntil());
			if (!availability.isFree(c.resources(), e.getStartsAt(), c.blockedUntil())) {
				continue;
			}
			String token = Tokens.newToken();
			WaitlistOffer o = offers.saveAndFlush(
					new WaitlistOffer(e.getBusinessId(), e.getId(), now, c.expiresAt(), Tokens.digest(token)));
			allocations.saveAllAndFlush(c.resources()
				.stream()
				.map(r -> Allocation.forOffer(o, r, e.getStartsAt(), c.blockedUntil()))
				.toList());
			e.offered();
			notices.announce(e, "waitlist.offered", Map.of("expiresAt", o.getExpiresAt().toString(), "link",
					properties.web().baseUrl() + "/offer/" + token));
			made++;
		}
		return made;
	}

	private boolean waitlistAllowed(UUID businessId) {
		return subscriptions.current(businessId)
			.filter(s -> s.allowsNewWork() && s.limits() != null && s.limits().allows(PlanLimits.WAITLIST))
			.isPresent();
	}

	private void requireWaitlist(UUID businessId) {
		subscriptions.requireNewWorkAllowed(businessId);
		if (!subscriptions.limitsFor(businessId).allows(PlanLimits.WAITLIST)) {
			throw ApiException.conflict("plan_feature_required",
					"The waiting list comes with the Professional and Business plans.");
		}
	}

	private void release(WaitlistOffer o, Instant now) {
		allocations.findByOfferIdAndReleasedAtIsNull(o.getId()).forEach(a -> a.release(now));
	}

	private long position(WaitlistEntry e) {
		return entries.countAhead(e.getSpaceId(), e.getStartsAt(), e.getEndsAt(), e.getQueuedAt()) + 1;
	}

	private WaitlistEntry byToken(String token) {
		return entries.findByTokenDigest(Tokens.digest(token))
			.orElseThrow(() -> ApiException.notFound("Waiting-list request"));
	}

	private GuestEntryView guestView(WaitlistEntry e, Ctx ctx) {
		ZoneId zone = ctx.zone();
		var start = e.getStartsAt().atZone(zone);
		var end = e.getEndsAt().atZone(zone);
		Instant offerExpires = e.getState() == WaitlistEntry.State.OFFERED
				? offers.findLive(e.getId()).map(WaitlistOffer::getExpiresAt).orElse(null) : null;
		return new GuestEntryView(e.getId(), e.getState().value(), ctx.business().name(), ctx.business().slug(),
				ctx.branch().name(), ctx.space().name(), ctx.branch().timeZone(), start.toLocalDate(),
				start.toLocalTime(), QuoteService.endTime(start, end), e.getStartsAt(), e.getEndsAt(), e.getQueuedAt(),
				e.getState() == WaitlistEntry.State.WAITING ? position(e) : null, offerExpires, e.getCloseReason());
	}

	private OfferView offerView(WaitlistOffer o, WaitlistEntry e, Ctx ctx) {
		ZoneId zone = ctx.zone();
		var start = e.getStartsAt().atZone(zone);
		var end = e.getEndsAt().atZone(zone);
		LocalDate date = start.toLocalDate();
		PolicyView policy = availability.policyOn(ctx, date).orElse(null);
		long total = pricing.price(e.getSpaceId(), zone, e.getStartsAt(), e.getEndsAt()).total();
		long deposit = policy == null ? 0 : Math.min(total, Money.percent(total, policy.depositBps()));
		String state = o.getState() == WaitlistOffer.State.OFFERED && !clock.instant().isBefore(o.getExpiresAt())
				? WaitlistOffer.State.EXPIRED.value() : o.getState().value();
		return new OfferView(state, o.getExpiresAt(), ctx.business().name(), ctx.business().slug(),
				ctx.branch().name(), ctx.branch().address(), ctx.space().name(), ctx.branch().timeZone(), date,
				start.toLocalTime(), QuoteService.endTime(start, end), e.getStartsAt(), e.getEndsAt(), total, deposit,
				policy == null ? 0 : policy.holdMin(), policy == null ? 0 : policy.cancelMin(),
				policy == null || policy.terms() == null ? Map.of() : policy.terms());
	}

	private static Instant min(Instant a, Instant b) {
		return a.isBefore(b) ? a : b;
	}

	/** Runs in its own transaction and turns a late overlap into a clean 409. */
	private <T> T overlapSafe(Supplier<T> work) {
		try {
			return tx.execute(status -> work.get());
		}
		catch (DataIntegrityViolationException ex) {
			if (!String.valueOf(ex.getMostSpecificCause().getMessage()).contains("allocations_no_overlap")) {
				throw ex;
			}
			throw ApiException.conflict("slot_taken", "That time was just taken.");
		}
	}

	private record Candidate(WaitlistEntry entry, Ctx ctx, List<UUID> resources, Instant blockedUntil,
			Instant expiresAt) {
	}

	public record GuestJoin(UUID spaceId, LocalDate date, LocalTime start, int durationMin, UUID contactCheckId,
			String name, String note) {
	}

	public record DeskJoin(UUID spaceId, LocalDate date, LocalTime start, int durationMin, String name, String email,
			String phone, String note) {
	}

	/** {@code token} opens the guest's entry page; only its digest is stored. */
	public record Joined(GuestEntryView entry, String token, String entryUrl) {
	}

	/** {@code position} counts open requests for an overlapping time, this one included; null once offered or closed. */
	public record GuestEntryView(UUID id, String state, String businessName, String slug, String branchName,
			String spaceName, String timeZone, LocalDate date, LocalTime start, LocalTime end, Instant startsAt,
			Instant endsAt, Instant queuedAt, Long position, Instant offerExpiresAt, String closeReason) {
	}

	/** What the guest sees through the offer link. Amounts in centavos, priced now; accepting makes the quote. */
	public record OfferView(String state, Instant expiresAt, String businessName, String slug, String branchName,
			String branchAddress, String spaceName, String timeZone, LocalDate date, LocalTime start, LocalTime end,
			Instant startsAt, Instant endsAt, long total, long deposit, int holdMin, int cancelMin,
			Map<String, Object> terms) {
	}

	public record StaffEntryView(UUID id, String state, UUID spaceId, String spaceName, LocalDate date,
			LocalTime start, LocalTime end, Instant startsAt, Instant endsAt, Instant queuedAt, Long position,
			BookingViews.CustomerSummary customer, String note, String addedBy, Instant offerExpiresAt,
			Instant closedAt, String closeReason) {
	}

}
