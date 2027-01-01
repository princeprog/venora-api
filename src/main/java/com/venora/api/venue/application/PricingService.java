package com.venora.api.venue.application;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.business.application.BranchService;
import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.money.Money;
import com.venora.api.venue.domain.PricingRule;
import com.venora.api.venue.domain.PricingRuleRepository;
import com.venora.api.venue.domain.Space;
import com.venora.api.venue.domain.SpaceRepository;

/**
 * Hourly rates by time of day. For each minute a special-date rule wins over a weekly rule, which wins over the
 * space's base rate; among rules of one kind the higher priority wins and equal priorities are rejected when saved.
 * A booking is split where the rate changes and at midnight, and each line is rounded to the centavo.
 */
@Service
public class PricingService {

	private final PricingRuleRepository rules;

	private final SpaceRepository spaces;

	private final BusinessAccess access;

	private final BranchService branches;

	private final ActivityRecorder activity;

	private final Clock clock;

	PricingService(PricingRuleRepository rules, SpaceRepository spaces, BusinessAccess access, BranchService branches,
			ActivityRecorder activity, Clock clock) {
		this.rules = rules;
		this.spaces = spaces;
		this.access = access;
		this.branches = branches;
		this.activity = activity;
		this.clock = clock;
	}

	@Transactional
	public RuleView create(UUID businessId, UUID spaceId, RuleInput in) {
		Space space = load(businessId, spaceId);
		access.require(businessId, Permissions.VENUE_MANAGE, space.getBranchId());
		validate(in);
		PricingRule candidate = new PricingRule(businessId, spaceId, in.name(), in.priority(), in.weekday(),
				in.specialDate(), in.starts(), in.ends(), in.hourlyRate(), in.validFrom(), in.validTo());
		for (PricingRule other : rules.findBySpaceIdOrderByValidFromAscPriorityDesc(spaceId)) {
			if (ties(candidate, other)) {
				throw ApiException.invalidField("priority", "\"" + other.getName()
						+ "\" has the same priority and covers part of the same time. Change the priority or the times.");
			}
		}
		PricingRule saved = rules.save(candidate);
		activity.record(businessId, "pricing_rule.added", "space", spaceId, null, describe(saved), null);
		return RuleView.of(saved);
	}

	/** Ends a rule after {@code lastDay}. A day before it starts withdraws a rule that never applied. */
	@Transactional
	public RuleView end(UUID businessId, UUID ruleId, LocalDate lastDay, String reason) {
		PricingRule rule = rules.findByIdAndBusinessId(ruleId, businessId)
			.orElseThrow(() -> ApiException.notFound("Pricing rule"));
		Space space = load(businessId, rule.getSpaceId());
		access.require(businessId, Permissions.VENUE_MANAGE, space.getBranchId());
		if (lastDay.isBefore(rule.getValidFrom().minusDays(1))) {
			throw ApiException.invalidField("lastDay", "Use the day before the rule starts or later.");
		}
		if (rule.getValidTo() != null && lastDay.isAfter(rule.getValidTo())) {
			throw ApiException.invalidField("lastDay", "The rule already ends on " + rule.getValidTo() + ".");
		}
		LocalDate today = LocalDate.now(clock.withZone(branches.get(businessId, space.getBranchId()).zone()));
		if (lastDay.isBefore(today.minusDays(1))) {
			throw ApiException.invalidField("lastDay", "Past prices cannot change. End the rule today or later.");
		}
		Map<String, Object> before = describe(rule);
		rule.endOn(lastDay);
		activity.record(businessId, "pricing_rule.ended", "space", rule.getSpaceId(), before, describe(rule), reason);
		return RuleView.of(rule);
	}

	@Transactional(readOnly = true)
	public List<RuleView> list(UUID businessId, UUID spaceId) {
		Space space = load(businessId, spaceId);
		access.requireRead(businessId, Permissions.CALENDAR_VIEW, space.getBranchId());
		return rules.findBySpaceIdOrderByValidFromAscPriorityDesc(spaceId).stream().map(RuleView::of).toList();
	}

	/** Staff preview of a price for local times in the branch time zone. */
	@Transactional(readOnly = true)
	public PriceBreakdown preview(UUID businessId, UUID spaceId, java.time.LocalDateTime startsAt,
			java.time.LocalDateTime endsAt) {
		Space space = load(businessId, spaceId);
		access.requireRead(businessId, Permissions.CALENDAR_VIEW, space.getBranchId());
		ZoneId zone = branches.get(businessId, space.getBranchId()).zone();
		return price(spaceId, zone, startsAt.atZone(zone).toInstant(), endsAt.atZone(zone).toInstant());
	}

	/** Whether the space has any price: a base rate or a rule. */
	@Transactional(readOnly = true)
	public boolean hasPrice(UUID spaceId) {
		Space space = spaces.findById(spaceId).orElseThrow(() -> ApiException.notFound("Space"));
		return space.getBaseHourly() > 0 || !rules.findBySpaceIdOrderByValidFromAscPriorityDesc(spaceId).isEmpty();
	}

	/** Prices a booking of {@code [start, end)} in the branch time zone. Callers check access. */
	@Transactional(readOnly = true)
	public PriceBreakdown price(UUID spaceId, ZoneId zone, Instant start, Instant end) {
		if (!end.isAfter(start)) {
			throw ApiException.invalidField("endsAt", "The end must be after the start.");
		}
		Space space = spaces.findById(spaceId).orElseThrow(() -> ApiException.notFound("Space"));
		List<PricingRule> all = rules.findBySpaceIdOrderByValidFromAscPriorityDesc(spaceId);
		List<PriceLine> lines = new ArrayList<>();
		ZonedDateTime cursor = start.atZone(zone);
		ZonedDateTime stop = end.atZone(zone);
		while (cursor.isBefore(stop)) {
			LocalDate date = cursor.toLocalDate();
			ZonedDateTime midnight = date.plusDays(1).atStartOfDay(zone);
			ZonedDateTime dayEnd = stop.isBefore(midnight) ? stop : midnight;
			int from = Minutes.of(cursor.toLocalTime());
			int to = dayEnd.equals(midnight) ? 1440 : Minutes.of(dayEnd.toLocalTime());
			priceDay(space, date, zone, from, to, all.stream().filter(r -> r.appliesOn(date)).toList(), lines);
			cursor = dayEnd;
		}
		long total = lines.stream().mapToLong(PriceLine::amount).sum();
		return new PriceBreakdown(List.copyOf(lines), total);
	}

	private static void priceDay(Space space, LocalDate date, ZoneId zone, int from, int to, List<PricingRule> day,
			List<PriceLine> out) {
		TreeSet<Integer> cuts = new TreeSet<>(List.of(from, to));
		for (PricingRule r : day) {
			int s = Minutes.of(r.getStarts());
			int e = Minutes.of(r.getEnds());
			if (s > from && s < to) {
				cuts.add(s);
			}
			if (e > from && e < to) {
				cuts.add(e);
			}
		}
		ZonedDateTime startOfDay = date.atStartOfDay(zone);
		List<Integer> points = List.copyOf(cuts);
		PricingRule current = winner(day, points.get(0), points.get(1)).orElse(null);
		int segmentStart = from;
		for (int i = 1; i < points.size() - 1; i++) {
			PricingRule next = winner(day, points.get(i), points.get(i + 1)).orElse(null);
			if (!same(next, current)) {
				out.add(line(space, startOfDay, segmentStart, points.get(i), current));
				segmentStart = points.get(i);
				current = next;
			}
		}
		out.add(line(space, startOfDay, segmentStart, to, current));
	}

	private static Optional<PricingRule> winner(List<PricingRule> day, int from, int to) {
		Comparator<PricingRule> order = Comparator.comparing(PricingRule::isSpecial)
			.thenComparingInt(PricingRule::getPriority);
		return day.stream()
			.filter(r -> Minutes.of(r.getStarts()) <= from && Minutes.of(r.getEnds()) >= to)
			.max(order);
	}

	private static boolean same(PricingRule a, PricingRule b) {
		return a == null ? b == null : b != null && a.getId().equals(b.getId());
	}

	private static PriceLine line(Space space, ZonedDateTime startOfDay, int from, int to, PricingRule rule) {
		long rate = rule == null ? space.getBaseHourly() : rule.getHourlyRate();
		int minutes = to - from;
		return new PriceLine(startOfDay.plusMinutes(from).toInstant(), startOfDay.plusMinutes(to).toInstant(),
				rule == null ? null : rule.getId(), rule == null ? "Base rate" : rule.getName(), rate, minutes,
				Money.prorate(rate, minutes));
	}

	private static boolean ties(PricingRule a, PricingRule b) {
		if (a.getPriority() != b.getPriority() || a.isSpecial() != b.isSpecial()) {
			return false;
		}
		boolean sameDay = a.isSpecial() ? a.getSpecialDate().equals(b.getSpecialDate())
				: a.getWeekday().equals(b.getWeekday());
		if (!sameDay) {
			return false;
		}
		boolean timeOverlap = a.getStarts().isBefore(b.getEnds()) && b.getStarts().isBefore(a.getEnds());
		LocalDate aEnd = a.getValidTo() == null ? LocalDate.MAX : a.getValidTo();
		LocalDate bEnd = b.getValidTo() == null ? LocalDate.MAX : b.getValidTo();
		boolean validOverlap = !a.getValidFrom().isAfter(bEnd) && !b.getValidFrom().isAfter(aEnd);
		return timeOverlap && validOverlap;
	}

	private static void validate(RuleInput in) {
		if (in.name() == null || in.name().isBlank()) {
			throw ApiException.invalidField("name", "Name the rule, for example \"Weekday peak\".");
		}
		if ((in.weekday() == null) == (in.specialDate() == null)) {
			throw ApiException.invalidField("weekday", "Choose a weekday or a special date, not both.");
		}
		if (in.weekday() != null && (in.weekday() < 1 || in.weekday() > 7)) {
			throw ApiException.invalidField("weekday", "Weekday must be 1 (Monday) to 7 (Sunday).");
		}
		if (in.starts() == null || in.ends() == null || !in.ends().isAfter(in.starts())) {
			throw ApiException.invalidField("ends", "The end time must be after the start time.");
		}
		if (in.priority() < 0 || in.priority() > 1000) {
			throw ApiException.invalidField("priority", "Use 0 to 1000.");
		}
		if (in.hourlyRate() < 0) {
			throw ApiException.invalidField("hourlyRate", "The rate cannot be negative.");
		}
		if (in.validFrom() == null) {
			throw ApiException.invalidField("validFrom", "Choose the first day the rule applies.");
		}
		if (in.validTo() != null && in.validTo().isBefore(in.validFrom())) {
			throw ApiException.invalidField("validTo", "The last day must be on or after the first day.");
		}
		if (in.specialDate() != null && (in.specialDate().isBefore(in.validFrom())
				|| (in.validTo() != null && in.specialDate().isAfter(in.validTo())))) {
			throw ApiException.invalidField("specialDate", "The special date must fall within the valid days.");
		}
	}

	private static Map<String, Object> describe(PricingRule r) {
		Map<String, Object> m = new java.util.LinkedHashMap<>();
		m.put("name", r.getName());
		m.put("priority", r.getPriority());
		m.put("day", r.isSpecial() ? r.getSpecialDate().toString() : "weekday " + r.getWeekday());
		m.put("time", r.getStarts() + "-" + r.getEnds());
		m.put("hourlyRate", r.getHourlyRate());
		m.put("validFrom", r.getValidFrom().toString());
		m.put("validTo", r.getValidTo() == null ? "open" : r.getValidTo().toString());
		return m;
	}

	private Space load(UUID businessId, UUID spaceId) {
		return spaces.findByIdAndBusinessId(spaceId, businessId).orElseThrow(() -> ApiException.notFound("Space"));
	}

	/** @param hourlyRate centavos per hour */
	public record RuleInput(String name, int priority, Integer weekday, LocalDate specialDate, LocalTime starts,
			LocalTime ends, long hourlyRate, LocalDate validFrom, LocalDate validTo) {
	}

	public record RuleView(UUID id, UUID spaceId, String name, int priority, Integer weekday, LocalDate specialDate,
			LocalTime starts, LocalTime ends, long hourlyRate, LocalDate validFrom, LocalDate validTo) {

		static RuleView of(PricingRule r) {
			return new RuleView(r.getId(), r.getSpaceId(), r.getName(), r.getPriority(), r.getWeekday(),
					r.getSpecialDate(), r.getStarts(), r.getEnds(), r.getHourlyRate(), r.getValidFrom(),
					r.getValidTo());
		}

	}

	/** One stretch at one rate. {@code ruleId} is empty for the base rate. */
	public record PriceLine(Instant startsAt, Instant endsAt, UUID ruleId, String label, long hourlyRate, int minutes,
			long amount) {
	}

	public record PriceBreakdown(List<PriceLine> lines, long total) {
	}

}
