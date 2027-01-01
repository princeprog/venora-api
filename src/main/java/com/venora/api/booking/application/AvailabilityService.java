package com.venora.api.booking.application;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.booking.application.BookingSpaces.Ctx;
import com.venora.api.booking.domain.Allocation;
import com.venora.api.booking.domain.AllocationRepository;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.json.TimeJson;
import com.venora.api.venue.application.Minutes;
import com.venora.api.venue.application.PolicyService;
import com.venora.api.venue.application.PolicyService.PolicyView;
import com.venora.api.venue.application.ScheduleService;
import com.venora.api.venue.application.SpaceService;
import com.venora.api.venue.application.SpaceService.SpaceView;

/**
 * Which start times are free for a duration. One check serves every channel: opening hours and exceptions, the
 * booking grid, notice, and active allocations of the space's sections including setup buffers.
 */
@Service
public class AvailabilityService {

	private static final int MAX_ALTERNATIVES = 3;

	private final BookingSpaces spaces;

	private final SpaceService spaceService;

	private final PolicyService policies;

	private final ScheduleService schedule;

	private final AllocationRepository allocations;

	private final Clock clock;

	AvailabilityService(BookingSpaces spaces, SpaceService spaceService, PolicyService policies,
			ScheduleService schedule, AllocationRepository allocations, Clock clock) {
		this.spaces = spaces;
		this.spaceService = spaceService;
		this.policies = policies;
		this.schedule = schedule;
		this.allocations = allocations;
		this.clock = clock;
	}

	/** Free start times on a local date. Public for published spaces; no customer details. */
	@Transactional(readOnly = true)
	public DayView day(UUID spaceId, LocalDate date, int durationMin) {
		Ctx ctx = spaces.load(spaceId);
		PolicyView policy = policyFor(ctx, date);
		requireDuration(policy, durationMin);
		return new DayView(spaceId, date, ctx.branch().timeZone(), durationMin, policy.intervalMin(),
				policy.minDurationMin(), policy.maxDurationMin(), free(ctx, policy, date, durationMin));
	}

	java.util.Optional<PolicyView> policyOn(Ctx ctx, LocalDate date) {
		return policies.effective(ctx.space().id(), date);
	}

	PolicyView policyFor(Ctx ctx, LocalDate date) {
		return policies.effective(ctx.space().id(), date)
			.orElseThrow(() -> ApiException.conflict("not_bookable", "This space takes no bookings on that date."));
	}

	static void requireDuration(PolicyView p, int durationMin) {
		if (durationMin < p.minDurationMin() || durationMin > p.maxDurationMin() || durationMin % p.intervalMin() != 0) {
			throw ApiException.invalidField("durationMin", "Choose %d to %d minutes in steps of %d."
				.formatted(p.minDurationMin(), p.maxDurationMin(), p.intervalMin()));
		}
	}

	/** Checks a requested time against hours, grid and notice, and returns its instants. */
	Window window(Ctx ctx, PolicyView p, LocalDate date, LocalTime start, int durationMin) {
		requireDuration(p, durationMin);
		int from = Minutes.of(start);
		int to = from + durationMin;
		boolean fits = schedule.openPeriods(ctx.space().id(), date)
			.stream()
			.anyMatch(period -> period.contains(from, to) && (from - period.start()) % p.intervalMin() == 0);
		if (!fits) {
			throw ApiException.invalidField("start", "Choose a start time when the space is open, in steps of "
					+ p.intervalMin() + " minutes.");
		}
		ZonedDateTime day = date.atStartOfDay(ctx.zone());
		Instant startsAt = day.plusMinutes(from).toInstant();
		if (startsAt.isBefore(earliest(ctx, p))) {
			throw ApiException.invalidField("start",
					ctx.staff() ? "That time has already passed." : "That time is too soon to book online.");
		}
		Instant endsAt = day.plusMinutes(to).toInstant();
		return new Window(date, from, to, startsAt, endsAt, endsAt.plus(p.bufferMin(), ChronoUnit.MINUTES));
	}

	/** Whether a booked interval still falls inside opening hours (they may have changed since the quote). */
	void requireOpen(Ctx ctx, Instant startsAt, Instant endsAt) {
		if (!isOpen(ctx, startsAt, endsAt)) {
			throw ApiException.conflict("outside_hours", "The venue is no longer open at that time. Choose another time.");
		}
	}

	boolean isOpen(Ctx ctx, Instant startsAt, Instant endsAt) {
		ZonedDateTime start = startsAt.atZone(ctx.zone());
		LocalDate date = start.toLocalDate();
		int from = Minutes.of(start.toLocalTime());
		int to = from + (int) ChronoUnit.MINUTES.between(startsAt, endsAt);
		return schedule.openPeriods(ctx.space().id(), date).stream().anyMatch(p -> p.contains(from, to));
	}

	/**
	 * The same checks as {@link #window} and {@link #isFree}, answered with a reason instead of an exception, for
	 * previews that look at many dates inside one transaction. Reasons: {@code not_bookable}, {@code duration},
	 * {@code closed}, {@code too_soon}, {@code taken}.
	 */
	Check check(Ctx ctx, LocalDate date, LocalTime start, int durationMin) {
		PolicyView p = policies.effective(ctx.space().id(), date).orElse(null);
		if (p == null || ctx.space().resourceIds().isEmpty()) {
			return new Check("not_bookable", null, p);
		}
		if (durationMin < p.minDurationMin() || durationMin > p.maxDurationMin() || durationMin % p.intervalMin() != 0) {
			return new Check("duration", null, p);
		}
		int from = Minutes.of(start);
		int to = from + durationMin;
		boolean fits = schedule.openPeriods(ctx.space().id(), date)
			.stream()
			.anyMatch(period -> period.contains(from, to) && (from - period.start()) % p.intervalMin() == 0);
		if (!fits) {
			return new Check("closed", null, p);
		}
		ZonedDateTime day = date.atStartOfDay(ctx.zone());
		Instant startsAt = day.plusMinutes(from).toInstant();
		Instant endsAt = day.plusMinutes(to).toInstant();
		Window w = new Window(date, from, to, startsAt, endsAt, endsAt.plus(p.bufferMin(), ChronoUnit.MINUTES));
		if (startsAt.isBefore(earliest(ctx, p))) {
			return new Check("too_soon", w, p);
		}
		return new Check(isFree(ctx.space().resourceIds(), startsAt, w.blockedUntil()) ? null : "taken", w, p);
	}

	List<Slot> free(Ctx ctx, PolicyView p, LocalDate date, int durationMin) {
		List<UUID> resources = ctx.space().resourceIds();
		if (resources.isEmpty()) {
			return List.of();
		}
		ZonedDateTime day = date.atStartOfDay(ctx.zone());
		Instant earliest = earliest(ctx, p);
		List<Allocation> busy = allocations.findBusy(resources, day.minusHours(12).toInstant(),
				day.plusHours(36).toInstant(), clock.instant());
		List<Slot> slots = new ArrayList<>();
		for (Minutes period : schedule.openPeriods(ctx.space().id(), date)) {
			for (int m = period.start(); m + durationMin <= period.end(); m += p.intervalMin()) {
				Instant s = day.plusMinutes(m).toInstant();
				Instant e = day.plusMinutes(m + durationMin).toInstant();
				if (s.isBefore(earliest) || overlaps(busy, s, e.plus(p.bufferMin(), ChronoUnit.MINUTES))) {
					continue;
				}
				slots.add(new Slot(text(m), text(m + durationMin), s, e));
			}
		}
		return slots;
	}

	/** Whether these resources are free over {@code [from, to)}, ignoring lapsed holds. */
	boolean isFree(Collection<UUID> resourceIds, Instant from, Instant to) {
		return resourceIds.isEmpty() || allocations.findBusy(resourceIds, from, to, clock.instant()).isEmpty();
	}

	/** Whether these resources are free over {@code [from, to)} apart from one booking's own allocations. */
	boolean isFreeExcept(Collection<UUID> resourceIds, Instant from, Instant to, UUID reservationId) {
		return resourceIds.isEmpty()
				|| allocations.findBusyExcluding(resourceIds, from, to, clock.instant(), reservationId).isEmpty();
	}

	/** Nearby free times for the same space, then other spaces in the branch at the requested time. */
	List<Alternative> alternatives(Ctx ctx, LocalDate date, int fromMinute, int durationMin) {
		List<Alternative> result = new ArrayList<>();
		PolicyView policy = policies.effective(ctx.space().id(), date).orElse(null);
		if (policy != null && durationMin % policy.intervalMin() == 0) {
			free(ctx, policy, date, durationMin).stream()
				.sorted(Comparator.comparingInt(s -> Math.abs(Minutes.of(TimeJson.parse(s.start())) - fromMinute)))
				.limit(MAX_ALTERNATIVES)
				.sorted(Comparator.comparing(Slot::startsAt))
				.forEach(s -> result.add(new Alternative(ctx.space().id(), ctx.space().name(), date, s)));
		}
		int others = 0;
		for (SpaceView other : spaceService.allInBusiness(ctx.businessId())) {
			if (others >= MAX_ALTERNATIVES || other.id().equals(ctx.space().id())
					|| !other.branchId().equals(ctx.branch().id()) || !other.bookable()
					|| (!ctx.staff() && other.publishedAt() == null)) {
				continue;
			}
			Ctx otherCtx = new Ctx(other, ctx.branch(), ctx.business(), ctx.staff());
			PolicyView otherPolicy = policies.effective(other.id(), date).orElse(null);
			if (otherPolicy == null || durationMin % otherPolicy.intervalMin() != 0
					|| durationMin < otherPolicy.minDurationMin() || durationMin > otherPolicy.maxDurationMin()) {
				continue;
			}
			var match = free(otherCtx, otherPolicy, date, durationMin).stream()
				.filter(s -> Minutes.of(TimeJson.parse(s.start())) == fromMinute)
				.findFirst();
			if (match.isPresent()) {
				result.add(new Alternative(other.id(), other.name(), date, match.get()));
				others++;
			}
		}
		return result;
	}

	ApiException slotTaken(Ctx ctx, LocalDate date, int fromMinute, int durationMin) {
		return new ApiException(org.springframework.http.HttpStatus.CONFLICT, "slot_taken",
				"That time was just taken. Choose one of the other times.",
				java.util.Map.of("alternatives", alternatives(ctx, date, fromMinute, durationMin)));
	}

	private Instant earliest(Ctx ctx, PolicyView p) {
		Instant now = clock.instant();
		return ctx.staff() ? now.minus(p.intervalMin(), ChronoUnit.MINUTES) : now.plus(p.noticeMin(), ChronoUnit.MINUTES);
	}

	private static boolean overlaps(List<Allocation> busy, Instant from, Instant to) {
		return busy.stream().anyMatch(a -> a.getStartsAt().isBefore(to) && from.isBefore(a.getEndsAt()));
	}

	private static String text(int minute) {
		return minute == 1440 ? "24:00" : "%02d:%02d".formatted(minute / 60, minute % 60);
	}

	record Window(LocalDate date, int fromMinute, int toMinute, Instant startsAt, Instant endsAt, Instant blockedUntil) {
	}

	/** {@code problem} is null when the time can be booked; {@code window} is null when it does not fit the day. */
	record Check(String problem, Window window, PolicyView policy) {

		boolean ok() {
			return problem == null;
		}

	}

	public record Slot(String start, String end, Instant startsAt, Instant endsAt) {
	}

	public record DayView(UUID spaceId, LocalDate date, String timeZone, int durationMin, int intervalMin,
			int minDurationMin, int maxDurationMin, List<Slot> slots) {
	}

	public record Alternative(UUID spaceId, String spaceName, LocalDate date, String start, String end,
			Instant startsAt, Instant endsAt) {

		Alternative(UUID spaceId, String spaceName, LocalDate date, Slot slot) {
			this(spaceId, spaceName, date, slot.start(), slot.end(), slot.startsAt(), slot.endsAt());
		}

	}

}
