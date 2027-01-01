package com.venora.api.booking.application;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.venora.api.access.application.AccessContext;
import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.billing.application.PlanLimits;
import com.venora.api.billing.application.SubscriptionService;
import com.venora.api.booking.application.AvailabilityService.Check;
import com.venora.api.booking.application.BookingSpaces.Ctx;
import com.venora.api.booking.application.BookingViews.ReservationView;
import com.venora.api.booking.application.FrontDeskService.MoveInput;
import com.venora.api.booking.application.HoldService.Claim;
import com.venora.api.booking.application.HoldService.Claimed;
import com.venora.api.booking.application.HoldService.Guest;
import com.venora.api.booking.application.HoldService.HoldResult;
import com.venora.api.booking.application.QuoteService.QuoteInput;
import com.venora.api.booking.application.QuoteService.QuoteView;
import com.venora.api.booking.domain.ContactCheck;
import com.venora.api.booking.domain.QuoteRepository;
import com.venora.api.booking.domain.Reservation;
import com.venora.api.booking.domain.ReservationRepository;
import com.venora.api.booking.domain.ReservationSeries;
import com.venora.api.booking.domain.ReservationSeriesRepository;
import com.venora.api.customer.application.Contacts;
import com.venora.api.customer.application.CustomerService;
import com.venora.api.customer.application.CustomerService.CustomerView;
import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.platform.application.RequestKeys;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.money.Money;
import com.venora.api.shared.persistence.AdvisoryLocks;
import com.venora.api.shared.security.CurrentUser;
import com.venora.api.venue.application.PricingService;

/**
 * Repeat bookings (Professional plan and up). Weekly dates are generated in the branch time zone and previewed with
 * their problems (closed, taken, too soon); nothing is reserved until the organizer books the dates they selected.
 * Booking rechecks every selected date under the resource locks and reserves all of them or none. Each date becomes
 * its own reservation with its own reference, balance and history. Later edits apply to one booking through the
 * usual endpoints, or to this and every later booking of the series here; started and finished games never change.
 */
@Service
public class SeriesService {

	public static final int MAX_DATES = 26;

	private final ReservationSeriesRepository series;

	private final ReservationRepository reservations;

	private final QuoteRepository quoteRows;

	private final BookingSpaces spaces;

	private final AvailabilityService availability;

	private final QuoteService quotes;

	private final HoldService holds;

	private final FrontDeskService desk;

	private final ContactCheckService checks;

	private final CustomerService customers;

	private final PricingService pricing;

	private final SubscriptionService subscriptions;

	private final BusinessAccess access;

	private final AdvisoryLocks locks;

	private final RequestKeys requestKeys;

	private final ReservationQueries queries;

	private final ActivityRecorder activity;

	private final TransactionTemplate tx;

	private final Clock clock;

	SeriesService(ReservationSeriesRepository series, ReservationRepository reservations, QuoteRepository quoteRows,
			BookingSpaces spaces, AvailabilityService availability, QuoteService quotes, HoldService holds,
			FrontDeskService desk, ContactCheckService checks, CustomerService customers, PricingService pricing,
			SubscriptionService subscriptions, BusinessAccess access, AdvisoryLocks locks, RequestKeys requestKeys,
			ReservationQueries queries, ActivityRecorder activity, PlatformTransactionManager transactions,
			Clock clock) {
		this.series = series;
		this.reservations = reservations;
		this.quoteRows = quoteRows;
		this.spaces = spaces;
		this.availability = availability;
		this.quotes = quotes;
		this.holds = holds;
		this.desk = desk;
		this.checks = checks;
		this.customers = customers;
		this.pricing = pricing;
		this.subscriptions = subscriptions;
		this.access = access;
		this.locks = locks;
		this.requestKeys = requestKeys;
		this.queries = queries;
		this.activity = activity;
		this.tx = new TransactionTemplate(transactions);
		this.clock = clock;
	}

	// ----- Preview

	/** Public for published spaces: every weekly date with its price, or the reason it cannot be booked. */
	@Transactional(readOnly = true)
	public SeriesPreview preview(Pattern pattern) {
		return preview(spaces.load(pattern.spaceId()), pattern);
	}

	/** The desk's preview, which may include unpublished spaces and times that started a moment ago. */
	@Transactional(readOnly = true)
	public SeriesPreview previewAtDesk(UUID businessId, Pattern pattern) {
		Ctx ctx = staffSpace(businessId, pattern.spaceId(), Permissions.CALENDAR_VIEW);
		return preview(ctx, pattern);
	}

	private SeriesPreview preview(Ctx ctx, Pattern pattern) {
		requireSeries(ctx.businessId());
		List<Occurrence> dates = new ArrayList<>();
		for (LocalDate date : dates(pattern)) {
			Check check = availability.check(ctx, date, pattern.start(), pattern.durationMin());
			var w = check.window();
			if (!check.ok()) {
				dates.add(new Occurrence(date, w == null ? null : w.startsAt(), w == null ? null : w.endsAt(), false,
						check.problem(), 0, 0));
				continue;
			}
			long total = pricing.price(ctx.space().id(), ctx.zone(), w.startsAt(), w.endsAt()).total();
			long deposit = Math.min(total, Money.percent(total, check.policy().depositBps()));
			dates.add(new Occurrence(date, w.startsAt(), w.endsAt(), true, null, total, deposit));
		}
		long available = dates.stream().filter(Occurrence::available).count();
		return new SeriesPreview(ctx.space().id(), ctx.space().name(), ctx.branch().id(), ctx.branch().timeZone(),
				"weekly", pattern.start(), end(pattern), pattern.durationMin(), pattern.date(), pattern.untilDate(),
				dates, available, dates.stream().filter(Occurrence::available).mapToLong(Occurrence::total).sum(),
				dates.stream().filter(Occurrence::available).mapToLong(Occurrence::deposit).sum());
	}

	// ----- Booking

	/** A guest books the selected dates after verifying an email or phone. Idempotent by request key. */
	public SeriesBooked bookOnline(GuestSeries in, String requestKey) {
		return overlapSafe(() -> {
			Ctx ctx = spaces.load(in.pattern().spaceId());
			var key = new RequestKeys.Key(ctx.businessId(), CurrentUser.findId().orElse(null), "online", "series",
					requestKey);
			return requestKeys.once(key, in, SeriesBooked.class, () -> {
				if (!in.acceptTerms()) {
					throw ApiException.invalidField("acceptTerms", "Accept the booking terms to continue.");
				}
				ContactCheck check = checks.requireUsable(in.contactCheckId(), ctx.businessId(),
						ContactCheck.Purpose.BOOKING);
				String email = check.getChannel() == ContactCheck.Channel.EMAIL ? check.getDestination() : null;
				String phone = check.getChannel() == ContactCheck.Channel.PHONE ? check.getDestination() : null;
				Reserved reserved = reserve(ctx, in.pattern(), in.dates(), new Guest(in.name(), email, phone, true),
						null, check.getId(), null);
				check.use(reserved.customerId(), clock.instant());
				return reserved.booked();
			});
		});
	}

	/** Staff book a regular team's dates for a call or a visit at the desk. */
	public SeriesBooked bookAtDesk(UUID businessId, DeskSeries in, String requestKey) {
		return overlapSafe(() -> {
			Ctx ctx = staffSpace(businessId, in.pattern().spaceId(), Permissions.BOOKINGS_MANAGE);
			var key = new RequestKeys.Key(businessId, CurrentUser.id(), "business:" + businessId, "desk-series",
					requestKey);
			return requestKeys.once(key, in, SeriesBooked.class,
					() -> reserve(ctx, in.pattern(), in.dates(), new Guest(in.name(), Contacts.email(in.email(), "email"),
							Contacts.phone(in.phone(), "phone"), false), CurrentUser.id(), null, in.staffNote())
						.booked());
		});
	}

	private Reserved reserve(Ctx ctx, Pattern pattern, List<LocalDate> selected, Guest guest, UUID createdBy,
			UUID checkId, String staffNote) {
		requireSeries(ctx.businessId());
		List<LocalDate> generated = dates(pattern);
		if (selected == null || selected.isEmpty()) {
			throw ApiException.invalidField("dates", "Choose at least one date.");
		}
		TreeSet<LocalDate> chosen = new TreeSet<>(selected);
		if (chosen.size() != selected.size() || !generated.containsAll(chosen)) {
			throw ApiException.invalidField("dates", "Choose each date once, from the dates in the preview.");
		}
		new TreeSet<>(ctx.space().resourceIds()).forEach(id -> locks.lock("resource", id));
		List<Map<String, Object>> conflicts = new ArrayList<>();
		for (LocalDate date : chosen) {
			Check check = availability.check(ctx, date, pattern.start(), pattern.durationMin());
			if (!check.ok()) {
				conflicts.add(Map.of("date", date.toString(), "reason", check.problem()));
			}
		}
		if (!conflicts.isEmpty()) {
			throw new ApiException(HttpStatus.CONFLICT, "series_conflict",
					"Some dates can no longer be booked. Check the dates again.", Map.of("conflicts", conflicts));
		}
		CustomerView customer = customers.findOrCreate(ctx.businessId(), guest.name(), guest.email(), guest.phone(),
				guest.verified());
		Instant firstStart = pattern.date().atTime(pattern.start()).atZone(ctx.zone()).toInstant();
		ReservationSeries row = series.save(new ReservationSeries(ctx.businessId(), ctx.branch().id(),
				ctx.space().id(), customer.id(), createdBy, firstStart, pattern.durationMin(), pattern.untilDate()));
		boolean staff = createdBy != null;
		List<HoldResult> booked = new ArrayList<>();
		for (LocalDate date : chosen) {
			QuoteView quote = quotes.create(ctx,
					new QuoteInput(ctx.space().id(), date, pattern.start(), pattern.durationMin(), List.of()));
			Claimed claimed = holds.claim(new Claim(quoteRows.findById(quote.id()).orElseThrow(),
					Reservation.Source.SERIES, guest, createdBy, checkId, staffNote, staff));
			claimed.reservation().joinSeries(row.getId());
			booked.add(holds.result(claimed));
		}
		if (staff) {
			activity.record(ctx.businessId(), "series.booked", "reservation_series", row.getId(), null,
					Map.of("dates", chosen.stream().map(LocalDate::toString).toList(), "spaceId",
							ctx.space().id().toString()), null);
		}
		return new Reserved(new SeriesBooked(row.getId(), booked, booked.stream().mapToLong(HoldResult::total).sum(),
				booked.stream().mapToLong(HoldResult::amountDueNow).sum()), customer.id());
	}

	// ----- Staff view and "this and future" changes

	@Transactional(readOnly = true)
	public SeriesView get(UUID businessId, UUID seriesId) {
		ReservationSeries s = series.findByIdAndBusinessId(seriesId, businessId)
			.orElseThrow(() -> ApiException.notFound("Repeat booking"));
		access.requireRead(businessId, Permissions.CALENDAR_VIEW, s.getBranchId());
		return view(s);
	}

	/**
	 * Cancels this booking and every later one in the series that has not started. Inside the cutoff each keeps its
	 * deposit as a fee unless a manager waives it, as for a single booking.
	 */
	@Transactional
	public SeriesView cancelFrom(UUID businessId, UUID seriesId, FromBooking in) {
		ReservationSeries s = series.lockByIdAndBusinessId(seriesId, businessId)
			.orElseThrow(() -> ApiException.notFound("Repeat booking"));
		AccessContext ctx = access.require(businessId, Permissions.BOOKINGS_MANAGE, s.getBranchId());
		if (in.reason() == null || in.reason().isBlank()) {
			throw ApiException.invalidField("reason", "Give a reason for canceling.");
		}
		if (in.waiveFee()) {
			ctx.require(Permissions.BOOKINGS_OVERRIDE_POLICY);
		}
		List<Reservation> targets = upcomingFrom(s, in.fromReservationId());
		String reason = in.reason().strip();
		for (Reservation r : targets) {
			desk.cancel(reservations.lockById(r.getId()).orElseThrow(), reason, in.waiveFee(), ctx.userId(), "staff");
		}
		if (reservations.findBySeriesIdOrderByStartsAt(s.getId())
			.stream()
			.noneMatch(r -> Reservation.State.OPEN.contains(r.getState()))) {
			s.cancel();
		}
		activity.record(businessId, "series.canceled_from", "reservation_series", s.getId(), null,
				Map.of("references", targets.stream().map(Reservation::getReference).toList(), "feeWaived",
						in.waiveFee()), reason);
		return view(s);
	}

	/**
	 * Moves this booking and every later one in the series that has not started to a new start time (and
	 * optionally another space) on the same dates. All move or none do; a conflict leaves every booking as it was.
	 */
	public SeriesView moveFrom(UUID businessId, UUID seriesId, MoveFrom in) {
		return overlapSafe(() -> {
			ReservationSeries s = series.lockByIdAndBusinessId(seriesId, businessId)
				.orElseThrow(() -> ApiException.notFound("Repeat booking"));
			access.require(businessId, Permissions.BOOKINGS_MANAGE, s.getBranchId());
			if (in.start() == null) {
				throw ApiException.invalidField("start", "Choose the new start time.");
			}
			List<Reservation> targets = upcomingFrom(s, in.fromReservationId());
			Ctx target = spaces.loadAsStaff(in.spaceId() == null ? s.getSpaceId() : in.spaceId());
			List<String> moved = new ArrayList<>();
			for (Reservation r : targets) {
				var start = r.getStartsAt().atZone(target.zone());
				int minutes = in.durationMin() != null ? in.durationMin()
						: (int) ChronoUnit.MINUTES.between(r.getStartsAt(), r.getEndsAt());
				UUID spaceId = in.spaceId() == null ? r.getSpaceId() : in.spaceId();
				boolean same = spaceId.equals(r.getSpaceId()) && start.toLocalTime().equals(in.start())
						&& minutes == ChronoUnit.MINUTES.between(r.getStartsAt(), r.getEndsAt());
				if (same) {
					continue;
				}
				desk.doMove(r.getId(), new MoveInput(spaceId, start.toLocalDate(), in.start(), minutes, in.consent(),
						in.reason()));
				moved.add(r.getReference());
			}
			if (moved.isEmpty()) {
				throw ApiException.conflict("no_change", "Choose a different time or space.");
			}
			activity.record(businessId, "series.moved_from", "reservation_series", s.getId(), null,
					Map.of("references", moved, "start", in.start().toString()), in.reason());
			return view(s);
		});
	}

	/** The chosen booking and later ones of the series that are still open and have not started. */
	private List<Reservation> upcomingFrom(ReservationSeries s, UUID fromReservationId) {
		List<Reservation> all = reservations.findBySeriesIdOrderByStartsAt(s.getId());
		Reservation from = all.stream()
			.filter(r -> r.getId().equals(fromReservationId))
			.findFirst()
			.orElseThrow(() -> ApiException.invalidField("fromReservationId", "Choose a booking of this series."));
		Instant now = clock.instant();
		Set<Reservation.State> changeable = Set.of(Reservation.State.HELD, Reservation.State.UNDER_REVIEW,
				Reservation.State.CONFIRMED);
		List<Reservation> targets = all.stream()
			.filter(r -> !r.getStartsAt().isBefore(from.getStartsAt()))
			.filter(r -> changeable.contains(r.getState()) && r.getStartsAt().isAfter(now))
			.toList();
		if (targets.isEmpty()) {
			throw ApiException.conflict("nothing_to_change",
					"No upcoming bookings in this series from that date can be changed.");
		}
		return targets;
	}

	private SeriesView view(ReservationSeries s) {
		Ctx ctx = spaces.loadAsStaff(s.getSpaceId());
		CustomerView c = customers.get(s.getBusinessId(), s.getCustomerId());
		var first = s.getFirstStart().atZone(ctx.zone());
		List<ReservationView> bookings = reservations.findBySeriesIdOrderByStartsAt(s.getId())
			.stream()
			.map(queries::view)
			.toList();
		return new SeriesView(s.getId(), s.getState().value(), s.getRecurrence(), s.getBranchId(), s.getSpaceId(),
				ctx.space().name(), ctx.branch().timeZone(), first.toLocalDate(), first.toLocalTime(),
				s.getDurationMin(), s.getUntilDate(),
				new BookingViews.CustomerSummary(c.id(), c.name(), c.email(), c.phone(), c.verifiedAt() != null),
				bookings);
	}

	// ----- Helpers

	private Ctx staffSpace(UUID businessId, UUID spaceId, String permission) {
		if (spaceId == null) {
			throw ApiException.invalidField("spaceId", "Choose a space.");
		}
		Ctx ctx = spaces.loadAsStaff(spaceId);
		if (!ctx.businessId().equals(businessId)) {
			throw ApiException.notFound("Space");
		}
		if (Permissions.CALENDAR_VIEW.equals(permission)) {
			access.requireRead(businessId, permission, ctx.branch().id());
		}
		else {
			access.require(businessId, permission, ctx.branch().id());
		}
		return ctx;
	}

	/** Weekly dates from the first date to the final date, inclusive. */
	static List<LocalDate> dates(Pattern p) {
		if (p.date() == null || p.start() == null) {
			throw ApiException.invalidField("date", "Choose the first date and start time.");
		}
		if (p.untilDate() == null || p.untilDate().isBefore(p.date())) {
			throw ApiException.invalidField("untilDate", "Choose a final date on or after the first date.");
		}
		List<LocalDate> dates = new ArrayList<>();
		for (LocalDate d = p.date(); !d.isAfter(p.untilDate()); d = d.plusWeeks(1)) {
			dates.add(d);
			if (dates.size() > MAX_DATES) {
				throw ApiException.invalidField("untilDate",
						"A repeat booking covers at most " + MAX_DATES + " weeks. Choose an earlier final date.");
			}
		}
		return dates;
	}

	private static LocalTime end(Pattern p) {
		int minute = com.venora.api.venue.application.Minutes.of(p.start()) + p.durationMin();
		return minute >= 1440 ? LocalTime.MAX : LocalTime.of(minute / 60, minute % 60);
	}

	private void requireSeries(UUID businessId) {
		subscriptions.requireNewWorkAllowed(businessId);
		if (!subscriptions.limitsFor(businessId).allows(PlanLimits.SERIES)) {
			throw ApiException.conflict("plan_feature_required",
					"Repeat bookings come with the Professional and Business plans.");
		}
	}

	/** Runs in its own transaction and turns a late overlap into a clean 409; nothing is kept. */
	private <T> T overlapSafe(Supplier<T> work) {
		try {
			return tx.execute(status -> work.get());
		}
		catch (DataIntegrityViolationException ex) {
			if (!String.valueOf(ex.getMostSpecificCause().getMessage()).contains("allocations_no_overlap")) {
				throw ex;
			}
			throw ApiException.conflict("slot_taken", "One of the times was just taken. Check the dates again.");
		}
	}

	/** Every {@code date} weekday from {@code date} to {@code untilDate}, at {@code start} for {@code durationMin}. */
	public record Pattern(UUID spaceId, LocalDate date, LocalDate untilDate, LocalTime start, int durationMin) {
	}

	/** {@code reason} is one of not_bookable, duration, closed, too_soon, taken. Amounts in centavos. */
	public record Occurrence(LocalDate date, Instant startsAt, Instant endsAt, boolean available, String reason,
			long total, long deposit) {
	}

	public record SeriesPreview(UUID spaceId, String spaceName, UUID branchId, String timeZone, String recurrence,
			LocalTime start, LocalTime end, int durationMin, LocalDate date, LocalDate untilDate,
			List<Occurrence> dates, long availableCount, long availableTotal, long availableDeposit) {
	}

	public record GuestSeries(Pattern pattern, List<LocalDate> dates, UUID contactCheckId, String name,
			boolean acceptTerms) {
	}

	public record DeskSeries(Pattern pattern, List<LocalDate> dates, String name, String email, String phone,
			String staffNote) {
	}

	/** One hold or confirmed booking per date, each with its own link; {@code dueNow} is the sum of deposits. */
	public record SeriesBooked(UUID seriesId, List<HoldResult> bookings, long total, long dueNow) {
	}

	private record Reserved(SeriesBooked booked, UUID customerId) {
	}

	public record FromBooking(UUID fromReservationId, String reason, boolean waiveFee) {
	}

	public record MoveFrom(UUID fromReservationId, UUID spaceId, LocalTime start, Integer durationMin,
			boolean consent, String reason) {
	}

	public record SeriesView(UUID id, String state, String recurrence, UUID branchId, UUID spaceId, String spaceName,
			String timeZone, LocalDate firstDate, LocalTime start, int durationMin, LocalDate untilDate,
			BookingViews.CustomerSummary customer, List<ReservationView> bookings) {
	}

}
