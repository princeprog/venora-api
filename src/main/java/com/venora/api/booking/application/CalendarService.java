package com.venora.api.booking.application;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.booking.application.ReservationBalances.Balance;
import com.venora.api.booking.domain.Allocation;
import com.venora.api.booking.domain.AllocationRepository;
import com.venora.api.booking.domain.BlockedSchedule;
import com.venora.api.booking.domain.BlockedScheduleRepository;
import com.venora.api.booking.domain.Quote;
import com.venora.api.booking.domain.QuoteRepository;
import com.venora.api.booking.domain.Reservation;
import com.venora.api.booking.domain.ReservationRepository;
import com.venora.api.booking.domain.WaitlistEntry;
import com.venora.api.booking.domain.WaitlistEntryRepository;
import com.venora.api.booking.domain.WaitlistOffer;
import com.venora.api.booking.domain.WaitlistOfferRepository;
import com.venora.api.business.application.BranchService;
import com.venora.api.business.application.BranchService.BranchView;
import com.venora.api.customer.application.CustomerService;
import com.venora.api.customer.application.CustomerService.CustomerView;
import com.venora.api.shared.json.TimeJson;
import com.venora.api.venue.application.ScheduleService;
import com.venora.api.venue.application.SpaceService;
import com.venora.api.venue.application.SpaceService.SpaceView;

/** The staff calendar for one branch and day, and the front desk's work list. Times are in the branch time zone. */
@Service
public class CalendarService {

	private static final Set<Reservation.State> SHOWN = EnumSet.of(Reservation.State.HELD,
			Reservation.State.UNDER_REVIEW, Reservation.State.CONFIRMED, Reservation.State.CHECKED_IN,
			Reservation.State.COMPLETED, Reservation.State.NO_SHOW);

	private final ReservationRepository reservations;

	private final BlockedScheduleRepository blocks;

	private final AllocationRepository allocations;

	private final QuoteRepository quotes;

	private final SpaceService spaces;

	private final ScheduleService schedule;

	private final BranchService branches;

	private final CustomerService customers;

	private final BookingViews views;

	private final BusinessAccess access;

	private final WaitlistOfferRepository offers;

	private final WaitlistEntryRepository entries;

	private final Clock clock;

	CalendarService(ReservationRepository reservations, BlockedScheduleRepository blocks,
			AllocationRepository allocations, QuoteRepository quotes, SpaceService spaces, ScheduleService schedule,
			BranchService branches, CustomerService customers, BookingViews views, BusinessAccess access,
			WaitlistOfferRepository offers, WaitlistEntryRepository entries, Clock clock) {
		this.offers = offers;
		this.entries = entries;
		this.reservations = reservations;
		this.blocks = blocks;
		this.allocations = allocations;
		this.quotes = quotes;
		this.spaces = spaces;
		this.schedule = schedule;
		this.branches = branches;
		this.customers = customers;
		this.views = views;
		this.access = access;
		this.clock = clock;
	}

	/** Checks that the caller may watch this branch's calendar. */
	@Transactional(readOnly = true)
	public void requireView(UUID businessId, UUID branchId) {
		access.requireRead(businessId, Permissions.CALENDAR_VIEW, branchId);
	}

	@Transactional(readOnly = true)
	public CalendarDay day(UUID businessId, UUID branchId, LocalDate date) {
		access.requireRead(businessId, Permissions.CALENDAR_VIEW, branchId);
		BranchView branch = branches.get(businessId, branchId);
		ZoneId zone = branch.zone();
		LocalDate day = date == null ? LocalDate.now(clock.withZone(zone)) : date;
		Instant from = day.atStartOfDay(zone).toInstant();
		Instant to = day.plusDays(1).atStartOfDay(zone).toInstant();
		List<SpaceView> branchSpaces = spaces.allInBusiness(businessId)
			.stream()
			.filter(s -> s.branchId().equals(branchId) && !"archived".equals(s.status()))
			.sorted(Comparator.comparing(SpaceView::name))
			.toList();
		List<Reservation> found = reservations.findByStates(businessId, branchId, SHOWN, from, to);
		Map<UUID, CustomerView> people = customers.byIds(businessId,
				found.stream().map(Reservation::getCustomerId).collect(Collectors.toSet()));
		List<BlockedSchedule> closures = blocks.findInRange(businessId, List.of(branchId), from, to)
			.stream()
			.filter(b -> b.getState() == BlockedSchedule.State.ACTIVE)
			.toList();
		Map<UUID, Set<UUID>> blockResources = closures.isEmpty() ? Map.of()
				: allocations.findByBlockIdInAndReleasedAtIsNull(closures.stream().map(BlockedSchedule::getId).toList())
					.stream()
					.collect(Collectors.groupingBy(Allocation::getBlockId,
							Collectors.mapping(Allocation::getResourceId, Collectors.toSet())));
		Map<UUID, Balance> money = views.balances(found);
		List<LiveOffer> live = liveOffers(businessId, branchSpaces, from, to);
		List<SpaceColumn> columns = new ArrayList<>();
		for (SpaceView space : branchSpaces) {
			List<String[]> open = schedule.openPeriods(space.id(), day)
				.stream()
				.map(p -> new String[] { text(p.start()), text(p.end()) })
				.toList();
			List<CalendarBooking> bookings = found.stream()
				.filter(r -> r.getSpaceId().equals(space.id()))
				.map(r -> booking(r, zone, people.get(r.getCustomerId()), money.get(r.getId())))
				.toList();
			Set<UUID> sections = new HashSet<>(space.resourceIds());
			List<CalendarBlock> closed = closures.stream()
				.filter(b -> overlaps(blockResources.get(b.getId()), sections))
				.map(b -> new CalendarBlock(b.getId(), b.getReason(), local(b.getStartsAt(), zone),
						local(b.getEndsAt(), zone), b.getStartsAt(), b.getEndsAt()))
				.toList();
			List<CalendarOffer> offered = live.stream()
				.filter(o -> overlaps(o.resources(), sections))
				.map(o -> new CalendarOffer(o.entry().getId(), o.guestName(), local(o.entry().getStartsAt(), zone),
						local(o.entry().getEndsAt(), zone), o.entry().getStartsAt(), o.entry().getEndsAt(),
						o.offer().getExpiresAt()))
				.toList();
			columns.add(new SpaceColumn(space.id(), space.name(), space.status(),
					open.stream().map(p -> new OpenPeriod(p[0], p[1])).toList(), bookings, closed, offered));
		}
		return new CalendarDay(branchId, branch.name(), branch.timeZone(), day, columns);
	}

	/** Today's work at the desk: arrivals, guests on court, proofs to review, holds, and sessions to close. */
	@Transactional(readOnly = true)
	public FrontDesk frontDesk(UUID businessId, UUID branchId) {
		access.requireRead(businessId, Permissions.CALENDAR_VIEW, branchId);
		BranchView branch = branches.get(businessId, branchId);
		ZoneId zone = branch.zone();
		Instant now = clock.instant();
		LocalDate today = LocalDate.now(clock.withZone(zone));
		Instant from = today.atStartOfDay(zone).toInstant();
		Instant to = today.plusDays(1).atStartOfDay(zone).toInstant();
		List<Reservation> found = reservations.findByStates(businessId, branchId, Reservation.State.OPEN,
				from.minus(1, ChronoUnit.DAYS), to);
		Map<UUID, CustomerView> people = customers.byIds(businessId,
				found.stream().map(Reservation::getCustomerId).collect(Collectors.toSet()));
		Map<UUID, String> spaceNames = spaces.findAll(found.stream().map(Reservation::getSpaceId).collect(Collectors.toSet()))
			.values()
			.stream()
			.collect(Collectors.toMap(SpaceView::id, SpaceView::name));
		Map<UUID, Balance> money = views.balances(found);
		Map<UUID, Integer> graceMin = quotes
			.findAllById(found.stream()
				.filter(r -> r.getState() == Reservation.State.CONFIRMED)
				.map(Reservation::getQuoteId)
				.collect(Collectors.toSet()))
			.stream()
			.collect(Collectors.toMap(Quote::getId, q -> q.termInt("graceMin")));
		List<DeskItem> arrivals = new ArrayList<>();
		List<DeskItem> onCourt = new ArrayList<>();
		List<DeskItem> toClose = new ArrayList<>();
		List<DeskItem> noShows = new ArrayList<>();
		List<DeskItem> reviews = new ArrayList<>();
		List<DeskItem> holds = new ArrayList<>();
		for (Reservation r : found) {
			DeskItem item = new DeskItem(booking(r, zone, people.get(r.getCustomerId()), money.get(r.getId())), r.getSpaceId(),
					spaceNames.get(r.getSpaceId()));
			switch (r.getState()) {
				case CONFIRMED -> {
					int grace = graceMin.get(r.getQuoteId());
					if (!now.isBefore(r.getStartsAt().plus(grace, ChronoUnit.MINUTES))) {
						noShows.add(item);
					}
					else if (r.getStartsAt().isBefore(to) && !r.getStartsAt().isBefore(from)) {
						arrivals.add(item);
					}
				}
				case CHECKED_IN -> (now.isBefore(r.getEndsAt()) ? onCourt : toClose).add(item);
				case UNDER_REVIEW -> reviews.add(item);
				case HELD -> holds.add(item);
				default -> {
				}
			}
		}
		return new FrontDesk(branchId, branch.name(), branch.timeZone(), today, arrivals, onCourt, toClose, noShows,
				reviews, holds);
	}

	/** Waiting-list offers that hold time on these spaces, with the guest each one is waiting for. */
	private List<LiveOffer> liveOffers(UUID businessId, List<SpaceView> branchSpaces, Instant from, Instant to) {
		Set<UUID> resources = branchSpaces.stream().flatMap(s -> s.resourceIds().stream()).collect(Collectors.toSet());
		if (resources.isEmpty()) {
			return List.of();
		}
		List<WaitlistOffer> found = offers.findLiveOn(resources, from, to);
		if (found.isEmpty()) {
			return List.of();
		}
		Map<UUID, Set<UUID>> held = allocations
			.findByOfferIdInAndReleasedAtIsNull(found.stream().map(WaitlistOffer::getId).toList())
			.stream()
			.collect(Collectors.groupingBy(Allocation::getOfferId,
					Collectors.mapping(Allocation::getResourceId, Collectors.toSet())));
		Map<UUID, WaitlistEntry> byId = entries.findAllById(found.stream().map(WaitlistOffer::getEntryId).toList())
			.stream()
			.collect(Collectors.toMap(WaitlistEntry::getId, e -> e));
		Map<UUID, CustomerView> people = customers.byIds(businessId,
				byId.values().stream().map(WaitlistEntry::getCustomerId).collect(Collectors.toSet()));
		return found.stream().map(o -> {
			WaitlistEntry e = byId.get(o.getEntryId());
			CustomerView guest = people.get(e.getCustomerId());
			return new LiveOffer(o, e, held.getOrDefault(o.getId(), Set.of()), guest == null ? null : guest.name());
		}).toList();
	}

	private record LiveOffer(WaitlistOffer offer, WaitlistEntry entry, Set<UUID> resources, String guestName) {
	}

	private CalendarBooking booking(Reservation r, ZoneId zone, CustomerView guest, Balance b) {
		ZonedDateTime start = r.getStartsAt().atZone(zone);
		ZonedDateTime end = r.getEndsAt().atZone(zone);
		return new CalendarBooking(r.getId(), r.getReference(), r.getState().value(), r.getSource().value(),
				start.toLocalDate(), start.toLocalTime(), QuoteService.endTime(start, end), r.getStartsAt(),
				r.getEndsAt(), guest == null ? null : guest.name(), r.getTotal(), r.getDeposit(), b.paid(), b.balance(),
				r.getHoldUntil(), r.getReviewDue(), r.getReviewEscalatedAt() != null);
	}

	private static boolean overlaps(Collection<UUID> a, Set<UUID> b) {
		return a != null && a.stream().anyMatch(b::contains);
	}

	private static String local(Instant at, ZoneId zone) {
		return TimeJson.format(at.atZone(zone).toLocalTime());
	}

	private static String text(int minute) {
		return minute == 1440 ? "24:00" : TimeJson.format(LocalTime.of(minute / 60, minute % 60));
	}

	public record CalendarDay(UUID branchId, String branchName, String timeZone, LocalDate date,
			List<SpaceColumn> spaces) {
	}

	/** {@code offers} are waiting-list offers holding time until a guest answers. */
	public record SpaceColumn(UUID spaceId, String name, String status, List<OpenPeriod> open,
			List<CalendarBooking> bookings, List<CalendarBlock> closures, List<CalendarOffer> offers) {
	}

	public record OpenPeriod(String start, String end) {
	}

	/** Names only; contacts are on the booking details. Amounts in centavos, {@code paid} is verified money. */
	public record CalendarBooking(UUID id, String reference, String state, String source, LocalDate date,
			LocalTime start, LocalTime end, Instant startsAt, Instant endsAt, String guestName, long total,
			long deposit, long paid, long balance, Instant holdUntil, Instant reviewDue, boolean reviewOverdue) {
	}

	public record CalendarBlock(UUID id, String reason, String start, String end, Instant startsAt, Instant endsAt) {
	}

	/** {@code id} is the waiting-list request's id. */
	public record CalendarOffer(UUID id, String guestName, String start, String end, Instant startsAt,
			Instant endsAt, Instant expiresAt) {
	}

	public record DeskItem(CalendarBooking booking, UUID spaceId, String spaceName) {
	}

	public record FrontDesk(UUID branchId, String branchName, String timeZone, LocalDate date,
			List<DeskItem> arrivals, List<DeskItem> onCourt, List<DeskItem> toClose, List<DeskItem> noShowCandidates,
			List<DeskItem> reviews, List<DeskItem> holds) {
	}

}
