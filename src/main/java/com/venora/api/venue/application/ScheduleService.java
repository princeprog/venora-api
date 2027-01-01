package com.venora.api.venue.application;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.business.application.BranchService;
import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.shared.error.ApiException;
import com.venora.api.venue.domain.CalendarException;
import com.venora.api.venue.domain.CalendarExceptionRepository;
import com.venora.api.venue.domain.OperatingHours;
import com.venora.api.venue.domain.OperatingHoursRepository;
import com.venora.api.venue.domain.Space;
import com.venora.api.venue.domain.SpaceRepository;

/**
 * Opening hours and dated exceptions, in the branch time zone. For a space and date the first match wins: space
 * exception, branch exception, space weekly hours, branch weekly hours.
 */
@Service
public class ScheduleService {

	private final OperatingHoursRepository hours;

	private final CalendarExceptionRepository exceptions;

	private final SpaceRepository spaces;

	private final BusinessAccess access;

	private final BranchService branches;

	private final ActivityRecorder activity;

	private final java.time.Clock clock;

	ScheduleService(OperatingHoursRepository hours, CalendarExceptionRepository exceptions, SpaceRepository spaces,
			BusinessAccess access, BranchService branches, ActivityRecorder activity, java.time.Clock clock) {
		this.clock = clock;
		this.hours = hours;
		this.exceptions = exceptions;
		this.spaces = spaces;
		this.access = access;
		this.branches = branches;
		this.activity = activity;
	}

	/** Replaces the branch's weekly hours from {@code effectiveFrom}. Earlier periods stay as history. */
	@Transactional
	public List<HoursView> setBranchHours(UUID businessId, UUID branchId, LocalDate effectiveFrom,
			List<Period> periods) {
		access.require(businessId, Permissions.VENUE_MANAGE, branchId);
		branches.get(businessId, branchId);
		replace(hours.findBranchHours(branchId), businessId, branchId, null, effectiveFrom, periods);
		activity.record(businessId, "hours.changed", "branch", branchId, null,
				Map.of("effectiveFrom", effectiveFrom.toString(), "periods", describe(periods)), null);
		return current(hours.findBranchHours(branchId), effectiveFrom);
	}

	/** Space-specific hours. An empty list returns the space to its branch's hours. */
	@Transactional
	public List<HoursView> setSpaceHours(UUID businessId, UUID spaceId, LocalDate effectiveFrom, List<Period> periods) {
		Space space = spaces.findByIdAndBusinessId(spaceId, businessId).orElseThrow(() -> ApiException.notFound("Space"));
		access.require(businessId, Permissions.VENUE_MANAGE, space.getBranchId());
		replace(hours.findSpaceHours(spaceId), businessId, space.getBranchId(), spaceId, effectiveFrom, periods);
		activity.record(businessId, "hours.changed", "space", spaceId, null,
				Map.of("effectiveFrom", effectiveFrom.toString(), "periods", describe(periods)), null);
		return current(hours.findSpaceHours(spaceId), effectiveFrom);
	}

	@Transactional(readOnly = true)
	public List<HoursView> branchHours(UUID businessId, UUID branchId, LocalDate on) {
		access.requireRead(businessId, Permissions.CALENDAR_VIEW, branchId);
		return current(hours.findBranchHours(branchId), on);
	}

	@Transactional(readOnly = true)
	public List<HoursView> spaceHours(UUID businessId, UUID spaceId, LocalDate on) {
		Space space = spaces.findByIdAndBusinessId(spaceId, businessId).orElseThrow(() -> ApiException.notFound("Space"));
		access.requireRead(businessId, Permissions.CALENDAR_VIEW, space.getBranchId());
		return current(hours.findSpaceHours(spaceId), on);
	}

	/** Weekly hours on the booking page; callers check that the venue is published. */
	@Transactional(readOnly = true)
	public List<HoursView> publicBranchHours(UUID branchId, LocalDate on) {
		return current(hours.findBranchHours(branchId), on);
	}

	@Transactional
	public ExceptionView addException(UUID businessId, UUID branchId, ExceptionInput input) {
		access.require(businessId, Permissions.VENUE_MANAGE, branchId);
		branches.get(businessId, branchId);
		if (input.spaceId() != null) {
			Space space = spaces.findByIdAndBusinessId(input.spaceId(), businessId)
				.filter(s -> s.getBranchId().equals(branchId))
				.orElseThrow(() -> ApiException.invalidField("spaceId", "Choose a space in this branch."));
			input = new ExceptionInput(space.getId(), input.localDate(), input.closed(), input.opens(), input.closes(),
					input.reason());
		}
		if (!input.closed() && (input.opens() == null || input.closes() == null || !input.closes().isAfter(input.opens()))) {
			throw ApiException.invalidField("closes", "Give opening and closing times, closing after opening.");
		}
		CalendarException saved = exceptions.save(new CalendarException(businessId, branchId, input.spaceId(),
				input.localDate(), input.closed(), input.opens(), input.closes(), input.reason()));
		activity.record(businessId, "calendar_exception.added", "calendar_exception", saved.getId(), null,
				Map.of("date", input.localDate().toString(), "closed", input.closed()), input.reason());
		return ExceptionView.of(saved);
	}

	@Transactional
	public ExceptionView deactivateException(UUID businessId, UUID exceptionId, String reason) {
		CalendarException exception = exceptions.findByIdAndBusinessId(exceptionId, businessId)
			.orElseThrow(() -> ApiException.notFound("Calendar exception"));
		access.require(businessId, Permissions.VENUE_MANAGE, exception.getBranchId());
		exception.deactivate();
		activity.record(businessId, "calendar_exception.removed", "calendar_exception", exceptionId, null, null, reason);
		return ExceptionView.of(exception);
	}

	@Transactional(readOnly = true)
	public List<ExceptionView> exceptions(UUID businessId, UUID branchId, LocalDate from, LocalDate to) {
		access.requireRead(businessId, Permissions.CALENDAR_VIEW, branchId);
		return exceptions.findActive(branchId, from, to).stream().map(ExceptionView::of).toList();
	}

	/** Opening periods for a space on a local date, as minutes after midnight. Empty when closed. */
	@Transactional(readOnly = true)
	public List<Minutes> openPeriods(UUID spaceId, LocalDate date) {
		Space space = spaces.findById(spaceId).orElseThrow(() -> ApiException.notFound("Space"));
		List<CalendarException> dated = exceptions.findActive(space.getBranchId(), date, date);
		var spaceException = dated.stream().filter(e -> spaceId.equals(e.getSpaceId())).findFirst();
		var branchException = dated.stream().filter(e -> e.getSpaceId() == null).findFirst();
		var exception = spaceException.or(() -> branchException);
		if (exception.isPresent()) {
			CalendarException e = exception.get();
			return e.isClosed() ? List.of() : List.of(Minutes.of(e.getOpens(), e.getCloses()));
		}
		int weekday = date.getDayOfWeek().getValue();
		List<OperatingHours> spaceHours = hours.findSpaceHours(spaceId)
			.stream()
			.filter(h -> h.appliesOn(date))
			.toList();
		List<OperatingHours> source = spaceHours.isEmpty()
				? hours.findBranchHours(space.getBranchId()).stream().filter(h -> h.appliesOn(date)).toList()
				: spaceHours;
		return source.stream()
			.filter(h -> h.getWeekday() == weekday)
			.map(h -> Minutes.of(h.getOpens(), h.getCloses()))
			.sorted(Comparator.comparingInt(Minutes::start))
			.toList();
	}

	/** Whether the space or its branch has weekly hours that are current or still to come. */
	@Transactional(readOnly = true)
	public boolean hasHours(UUID spaceId, UUID branchId) {
		LocalDate today = LocalDate.now(clock.withZone(branches.get(spaces.findById(spaceId).orElseThrow().getBusinessId(), branchId).zone()));
		java.util.function.Predicate<OperatingHours> live = h -> h.getEffectiveTo() == null
				|| !h.getEffectiveTo().isBefore(today);
		return hours.findSpaceHours(spaceId).stream().anyMatch(live)
				|| hours.findBranchHours(branchId).stream().anyMatch(live);
	}

	private void replace(List<OperatingHours> existing, UUID businessId, UUID branchId, UUID spaceId,
			LocalDate effectiveFrom, List<Period> periods) {
		validate(periods);
		for (OperatingHours row : existing) {
			if (!row.getEffectiveFrom().isBefore(effectiveFrom)) {
				// Never took effect: replaced outright.
				hours.delete(row);
			}
			else if (row.getEffectiveTo() == null || !row.getEffectiveTo().isBefore(effectiveFrom)) {
				row.endOn(effectiveFrom.minusDays(1));
			}
		}
		hours.flush();
		for (Period p : periods) {
			hours.save(new OperatingHours(businessId, branchId, spaceId, p.weekday(), p.opens(), p.closes(),
					effectiveFrom));
		}
	}

	private static void validate(List<Period> periods) {
		Map<Integer, List<Period>> byDay = periods.stream().collect(Collectors.groupingBy(Period::weekday));
		for (Period p : periods) {
			if (p.weekday() < 1 || p.weekday() > 7) {
				throw ApiException.invalidField("periods", "Weekday must be 1 (Monday) to 7 (Sunday).");
			}
			if (!p.closes().isAfter(p.opens())) {
				throw ApiException.invalidField("periods", "Closing time must be after opening time on "
						+ DayOfWeek.of(p.weekday()) + ".");
			}
		}
		for (List<Period> day : byDay.values()) {
			List<Period> sorted = new ArrayList<>(day);
			sorted.sort(Comparator.comparing(Period::opens));
			for (int i = 1; i < sorted.size(); i++) {
				if (sorted.get(i).opens().isBefore(sorted.get(i - 1).closes())) {
					throw ApiException.invalidField("periods",
							"Periods on " + DayOfWeek.of(sorted.get(i).weekday()) + " overlap.");
				}
			}
		}
	}

	private static List<HoursView> current(List<OperatingHours> rows, LocalDate on) {
		LocalDate latestStart = rows.stream()
			.map(OperatingHours::getEffectiveFrom)
			.filter(d -> !d.isAfter(on))
			.max(LocalDate::compareTo)
			.orElse(null);
		return rows.stream()
			.filter(h -> h.appliesOn(on) || (latestStart == null && !h.getEffectiveFrom().isBefore(on)))
			.map(h -> new HoursView(h.getWeekday(), h.getOpens(), h.getCloses(), h.getEffectiveFrom(), h.getEffectiveTo()))
			.toList();
	}

	private static List<String> describe(List<Period> periods) {
		return periods.stream().map(p -> p.weekday() + " " + p.opens() + "-" + p.closes()).toList();
	}

	public record Period(int weekday, LocalTime opens, LocalTime closes) {
	}

	public record HoursView(int weekday, LocalTime opens, LocalTime closes, LocalDate effectiveFrom,
			LocalDate effectiveTo) {
	}

	public record ExceptionInput(UUID spaceId, LocalDate localDate, boolean closed, LocalTime opens, LocalTime closes,
			String reason) {
	}

	public record ExceptionView(UUID id, UUID branchId, UUID spaceId, LocalDate localDate, boolean closed,
			LocalTime opens, LocalTime closes, String reason, boolean active) {

		static ExceptionView of(CalendarException e) {
			return new ExceptionView(e.getId(), e.getBranchId(), e.getSpaceId(), e.getLocalDate(), e.isClosed(),
					e.getOpens(), e.getCloses(), e.getReason(), e.isActive());
		}

	}

}
