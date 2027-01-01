package com.venora.api.reporting.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.application.AccessContext;
import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.shared.error.ApiException;
import com.venora.api.venue.application.Minutes;
import com.venora.api.venue.application.ScheduleService;

/**
 * The guide's five reports, read straight from the ledgers. Dates are local to each branch. Only verified payments
 * count; proofs waiting for review add nothing. Reports and exports keep working when the subscription has expired.
 */
@Service
public class ReportService {

	private static final int MAX_DAYS = 366;

	private static final int MAX_UTILIZATION_DAYS = 92;

	private final JdbcClient jdbc;

	private final BusinessAccess access;

	private final ScheduleService schedules;

	private final Clock clock;

	ReportService(JdbcClient jdbc, BusinessAccess access, ScheduleService schedules, Clock clock) {
		this.jdbc = jdbc;
		this.access = access;
		this.schedules = schedules;
		this.clock = clock;
	}

	/** Verified payments by the day they were received, minus completed refunds on the day they were sent. */
	@Transactional(readOnly = true)
	public CollectionsReport collections(UUID businessId, UUID branchId, LocalDate from, LocalDate to) {
		Scope scope = scope(businessId, branchId);
		range(from, to, MAX_DAYS);
		List<CollectionRow> rows = scope.empty() ? List.of() : jdbc.sql("""
				with pay as (
				    select (p.received_at at time zone b.time_zone)::date as day, p.branch_id, p.method,
				           count(*) as n, sum(p.amount) as amount
				    from payment.payments p
				    join business.branches b on b.id = p.branch_id
				    where p.business_id = :business
				      and (p.received_at at time zone b.time_zone)::date between :from and :to
				""" + scope.clause("p.branch_id") + """
				    group by 1, 2, 3
				), ref as (
				    select (f.processed_at at time zone b.time_zone)::date as day, f.branch_id, p.method,
				           sum(f.amount) as amount
				    from payment.refunds f
				    join payment.payments p on p.id = f.payment_id
				    join business.branches b on b.id = f.branch_id
				    where f.business_id = :business and f.state = 'completed'
				      and (f.processed_at at time zone b.time_zone)::date between :from and :to
				""" + scope.clause("f.branch_id") + """
				    group by 1, 2, 3
				)
				select coalesce(pay.day, ref.day) as day, br.id as branch_id, br.name as branch_name,
				       coalesce(pay.method, ref.method) as method, coalesce(pay.n, 0) as payments,
				       coalesce(pay.amount, 0) as collected, coalesce(ref.amount, 0) as refunded
				from pay
				full join ref on ref.day = pay.day and ref.branch_id = pay.branch_id and ref.method = pay.method
				join business.branches br on br.id = coalesce(pay.branch_id, ref.branch_id)
				order by 1, 3, 4
				""")
			.params(scope.params(Map.of("from", from, "to", to)))
			.query((rs, i) -> new CollectionRow(rs.getObject("day", LocalDate.class),
					rs.getObject("branch_id", UUID.class), rs.getString("branch_name"), rs.getString("method"),
					rs.getInt("payments"), rs.getLong("collected"), rs.getLong("refunded"),
					rs.getLong("collected") - rs.getLong("refunded")))
			.list();
		Map<String, long[]> methods = new TreeMap<>();
		for (CollectionRow r : rows) {
			long[] t = methods.computeIfAbsent(r.method(), m -> new long[2]);
			t[0] += r.collected();
			t[1] += r.refunded();
		}
		List<MethodTotal> byMethod = methods.entrySet()
			.stream()
			.map(e -> new MethodTotal(e.getKey(), e.getValue()[0], e.getValue()[1], e.getValue()[0] - e.getValue()[1]))
			.toList();
		long collected = byMethod.stream().mapToLong(MethodTotal::collected).sum();
		long refunded = byMethod.stream().mapToLong(MethodTotal::refunded).sum();
		return new CollectionsReport(from, to, rows, byMethod, collected, refunded, collected - refunded);
	}

	/**
	 * Final charges of completed bookings by the day they were played, with add-ons, discounts and corrections
	 * apart from rental. Cancellation fees are listed separately, by the booking's date.
	 */
	@Transactional(readOnly = true)
	public RentalsReport rentals(UUID businessId, UUID branchId, LocalDate from, LocalDate to) {
		Scope scope = scope(businessId, branchId);
		range(from, to, MAX_DAYS);
		Map<String, Object> params = scope.params(Map.of("from", from, "to", to));
		Map<String, RentalRow> rows = new TreeMap<>();
		if (!scope.empty()) {
			jdbc.sql("""
					select (r.starts_at at time zone br.time_zone)::date as day, br.id as branch_id,
					       br.name as branch_name, count(*) as bookings,
					       coalesce(sum(i.rental), 0) + coalesce(sum(a.rental), 0) as rental,
					       coalesce(sum(i.extras), 0) + coalesce(sum(a.extras), 0) as add_ons,
					       coalesce(sum(i.discounts), 0) + coalesce(sum(a.discounts), 0) as discounts,
					       coalesce(sum(i.fees), 0) + coalesce(sum(a.fees), 0) as fees,
					       coalesce(sum(a.corrections), 0) as corrections
					from booking.reservations r
					join business.branches br on br.id = r.branch_id
					left join lateral (
					    select sum(amount) filter (where kind = 'rental') as rental,
					           sum(amount) filter (where kind = 'extra') as extras,
					           sum(amount) filter (where kind = 'discount') as discounts,
					           sum(amount) filter (where kind = 'fee') as fees
					    from booking.reservation_items where reservation_id = r.id
					) i on true
					left join lateral (
					    select sum(amount) filter (where kind in ('reprice', 'extra_time')) as rental,
					           sum(amount) filter (where kind = 'extra') as extras,
					           sum(amount) filter (where kind = 'discount') as discounts,
					           sum(amount) filter (where kind = 'fee') as fees,
					           sum(amount) filter (where kind = 'correction') as corrections
					    from payment.adjustments where reservation_id = r.id
					) a on true
					where r.business_id = :business and r.state = 'completed'
					  and (r.starts_at at time zone br.time_zone)::date between :from and :to
					""" + scope.clause("r.branch_id") + """
					group by 1, 2, 3
					""")
				.params(params)
				.query((rs, i) -> {
					long rental = rs.getLong("rental");
					long addOns = rs.getLong("add_ons");
					long discounts = rs.getLong("discounts");
					long fees = rs.getLong("fees");
					long corrections = rs.getLong("corrections");
					return new RentalRow(rs.getObject("day", LocalDate.class), rs.getObject("branch_id", UUID.class),
							rs.getString("branch_name"), rs.getInt("bookings"), rental, addOns, discounts, fees,
							corrections, rental + addOns + discounts + fees + corrections, 0);
				})
				.list()
				.forEach(r -> rows.put(r.date() + "|" + r.branchName() + "|" + r.branchId(), r));
			jdbc.sql("""
					select (r.starts_at at time zone br.time_zone)::date as day, br.id as branch_id,
					       br.name as branch_name, sum(a.amount) as fees
					from payment.adjustments a
					join booking.reservations r on r.id = a.reservation_id
					join business.branches br on br.id = r.branch_id
					where a.business_id = :business and a.kind = 'fee' and r.state in ('canceled', 'no_show')
					  and (r.starts_at at time zone br.time_zone)::date between :from and :to
					""" + scope.clause("r.branch_id") + """
					group by 1, 2, 3
					""")
				.params(params)
				.query((rs, i) -> new RentalRow(rs.getObject("day", LocalDate.class),
						rs.getObject("branch_id", UUID.class), rs.getString("branch_name"), 0, 0, 0, 0, 0, 0, 0,
						rs.getLong("fees")))
				.list()
				.forEach(f -> rows.merge(f.date() + "|" + f.branchName() + "|" + f.branchId(), f,
						(a, b) -> new RentalRow(a.date(), a.branchId(), a.branchName(), a.bookings(), a.rental(),
								a.addOns(), a.discounts(), a.fees(), a.corrections(), a.total(),
								a.cancellationFees() + b.cancellationFees())));
		}
		List<RentalRow> list = List.copyOf(rows.values());
		return new RentalsReport(from, to, list, new RentalTotals(list.stream().mapToInt(RentalRow::bookings).sum(),
				list.stream().mapToLong(RentalRow::rental).sum(), list.stream().mapToLong(RentalRow::addOns).sum(),
				list.stream().mapToLong(RentalRow::discounts).sum(), list.stream().mapToLong(RentalRow::fees).sum(),
				list.stream().mapToLong(RentalRow::corrections).sum(), list.stream().mapToLong(RentalRow::total).sum(),
				list.stream().mapToLong(RentalRow::cancellationFees).sum()));
	}

	/** Money still due on confirmed, checked-in and completed bookings, and refunds still owed, as of now. */
	@Transactional(readOnly = true)
	public OutstandingReport outstanding(UUID businessId, UUID branchId) {
		Scope scope = scope(businessId, branchId);
		Instant now = clock.instant();
		if (scope.empty()) {
			return new OutstandingReport(now, List.of(), 0, List.of(), 0);
		}
		List<BalanceRow> balances = jdbc.sql("""
				select * from (
				    select r.id, r.reference, r.branch_id, br.name as branch_name, br.time_zone,
				           s.name as space_name, c.name as customer_name, r.state, r.starts_at, r.ends_at,
				           r.total + coalesce(a.amount, 0) as charges,
				           coalesce(p.amount, 0) - coalesce(f.amount, 0) as paid
				    from booking.reservations r
				    join business.branches br on br.id = r.branch_id
				    join venue.spaces s on s.id = r.space_id
				    join customer.customers c on c.id = r.customer_id
				    left join lateral (select sum(amount) as amount from payment.adjustments
				                       where reservation_id = r.id) a on true
				    left join lateral (select sum(amount) as amount from payment.payments
				                       where reservation_id = r.id) p on true
				    left join lateral (select sum(amount) as amount from payment.refunds
				                       where reservation_id = r.id and state = 'completed') f on true
				    where r.business_id = :business and r.state in ('confirmed', 'checked_in', 'completed')
				""" + scope.clause("r.branch_id") + """
				) x
				where charges - paid > 0
				order by starts_at, reference
				""")
			.params(scope.params(Map.of()))
			.query((rs, i) -> new BalanceRow(rs.getObject("id", UUID.class), rs.getString("reference"),
					rs.getObject("branch_id", UUID.class), rs.getString("branch_name"), rs.getString("time_zone"),
					rs.getString("space_name"), rs.getString("customer_name"), rs.getString("state"),
					rs.getTimestamp("starts_at").toInstant(), rs.getTimestamp("ends_at").toInstant(),
					rs.getLong("charges"), rs.getLong("paid"), rs.getLong("charges") - rs.getLong("paid")))
			.list();
		List<RefundOwedRow> owed = jdbc.sql("""
				select f.id, f.reservation_id, r.reference, f.branch_id, br.name as branch_name, f.amount, f.state,
				       f.reason, f.created_at
				from payment.refunds f
				join booking.reservations r on r.id = f.reservation_id
				join business.branches br on br.id = f.branch_id
				where f.business_id = :business and f.state in ('pending', 'approved', 'failed')
				""" + scope.clause("f.branch_id") + """
				order by f.created_at
				""")
			.params(scope.params(Map.of()))
			.query((rs, i) -> new RefundOwedRow(rs.getObject("id", UUID.class),
					rs.getObject("reservation_id", UUID.class), rs.getString("reference"),
					rs.getObject("branch_id", UUID.class), rs.getString("branch_name"), rs.getLong("amount"),
					rs.getString("state"), rs.getString("reason"), rs.getTimestamp("created_at").toInstant()))
			.list();
		return new OutstandingReport(now, balances, balances.stream().mapToLong(BalanceRow::balance).sum(), owed,
				owed.stream().mapToLong(RefundOwedRow::amount).sum());
	}

	/**
	 * Section-minutes per branch and day. Sellable time is the opening hours of the spaces that use each section,
	 * minus closures. Booked counts confirmed, checked-in and completed bookings; actual use counts checked-in and
	 * completed ones. Holds and canceled bookings count for neither.
	 */
	@Transactional(readOnly = true)
	public UtilizationReport utilization(UUID businessId, UUID branchId, LocalDate from, LocalDate to) {
		Scope scope = scope(businessId, branchId);
		range(from, to, MAX_UTILIZATION_DAYS);
		if (scope.empty()) {
			return new UtilizationReport(from, to, List.of(), new UtilizationTotals(0, 0, 0, 0, 0));
		}
		Map<String, Object> params = scope.params(Map.of());
		Map<UUID, BranchInfo> branches = new LinkedHashMap<>();
		jdbc.sql("select id, name, time_zone from business.branches where business_id = :business"
				+ scope.clause("id") + " order by name")
			.params(params)
			.query((rs, i) -> new BranchInfo(rs.getObject("id", UUID.class), rs.getString("name"),
					ZoneId.of(rs.getString("time_zone"))))
			.list()
			.forEach(b -> branches.put(b.id(), b));
		Map<UUID, UUID> sectionBranch = new HashMap<>();
		Map<UUID, List<UUID>> sectionSpaces = new HashMap<>();
		jdbc.sql("""
				select r.id, r.branch_id, sr.space_id
				from venue.resources r
				join venue.space_resources sr on sr.resource_id = r.id
				join venue.spaces s on s.id = sr.space_id and s.status = 'active'
				where r.business_id = :business and r.kind = 'section' and r.status = 'active'
				""" + scope.clause("r.branch_id"))
			.params(params)
			.query((rs, i) -> new UUID[] { rs.getObject("id", UUID.class), rs.getObject("branch_id", UUID.class),
					rs.getObject("space_id", UUID.class) })
			.list()
			.forEach(row -> {
				sectionBranch.put(row[0], row[1]);
				sectionSpaces.computeIfAbsent(row[0], k -> new ArrayList<>()).add(row[2]);
			});
		if (sectionBranch.isEmpty()) {
			return new UtilizationReport(from, to, List.of(), new UtilizationTotals(0, 0, 0, 0, 0));
		}
		Instant windowStart = branches.values()
			.stream()
			.map(b -> from.atStartOfDay(b.zone()).toInstant())
			.min(Comparator.naturalOrder())
			.orElseThrow();
		Instant windowEnd = branches.values()
			.stream()
			.map(b -> to.plusDays(1).atStartOfDay(b.zone()).toInstant())
			.max(Comparator.naturalOrder())
			.orElseThrow();
		Map<UUID, List<Busy>> busy = new HashMap<>();
		jdbc.sql("""
				select a.resource_id,
				       greatest(a.starts_at, coalesce(r.starts_at, a.starts_at)) as s,
				       least(a.ends_at, coalesce(r.ends_at, a.ends_at)) as e,
				       a.block_id is not null as closure, r.state
				from booking.allocations a
				left join booking.reservations r on r.id = a.reservation_id
				where a.business_id = :business and a.resource_id in (:sections)
				  and a.blocking and a.released_at is null
				  and a.starts_at < :windowEnd and a.ends_at > :windowStart
				  and (a.block_id is not null or r.state in ('confirmed', 'checked_in', 'completed'))
				""")
			.param("business", businessId)
			.param("sections", sectionBranch.keySet())
			.param("windowStart", java.sql.Timestamp.from(windowStart))
			.param("windowEnd", java.sql.Timestamp.from(windowEnd))
			.query((rs, i) -> new Busy(rs.getObject("resource_id", UUID.class), rs.getTimestamp("s").toInstant(),
					rs.getTimestamp("e").toInstant(), rs.getBoolean("closure"), rs.getString("state")))
			.list()
			.forEach(b -> busy.computeIfAbsent(b.resourceId(), k -> new ArrayList<>()).add(b));
		Map<String, List<Minutes>> hours = new HashMap<>();
		List<UtilizationRow> rows = new ArrayList<>();
		for (BranchInfo branch : branches.values()) {
			List<UUID> sections = sectionBranch.entrySet()
				.stream()
				.filter(e -> e.getValue().equals(branch.id()))
				.map(Map.Entry::getKey)
				.sorted()
				.toList();
			if (sections.isEmpty()) {
				continue;
			}
			for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
				ZonedDateTime dayStart = day.atStartOfDay(branch.zone());
				int length = (int) Duration.between(dayStart, day.plusDays(1).atStartOfDay(branch.zone())).toMinutes();
				long sellable = 0;
				long booked = 0;
				long used = 0;
				for (UUID section : sections) {
					boolean[] open = new boolean[length];
					for (UUID space : sectionSpaces.get(section)) {
						LocalDate d = day;
						for (Minutes m : hours.computeIfAbsent(space + "|" + day, k -> schedules.openPeriods(space, d))) {
							for (int x = Math.max(0, m.start()); x < Math.min(length, m.end()); x++) {
								open[x] = true;
							}
						}
					}
					byte[] state = new byte[length];
					for (Busy b : busy.getOrDefault(section, List.of())) {
						int s = (int) Math.max(0, ChronoUnit.MINUTES.between(dayStart.toInstant(), b.startsAt()));
						int e = (int) Math.min(length, ChronoUnit.MINUTES.between(dayStart.toInstant(), b.endsAt()));
						byte mark = b.closure() ? (byte) 3
								: ("checked_in".equals(b.state()) || "completed".equals(b.state())) ? (byte) 2 : (byte) 1;
						for (int x = s; x < e; x++) {
							state[x] = (byte) Math.max(state[x], mark);
						}
					}
					for (int x = 0; x < length; x++) {
						if (!open[x] || state[x] == 3) {
							continue;
						}
						sellable++;
						if (state[x] >= 1) {
							booked++;
						}
						if (state[x] == 2) {
							used++;
						}
					}
				}
				rows.add(new UtilizationRow(day, branch.id(), branch.name(), sections.size(), sellable, booked, used,
						bp(booked, sellable), bp(used, sellable)));
			}
		}
		long sellable = rows.stream().mapToLong(UtilizationRow::sellableMinutes).sum();
		long booked = rows.stream().mapToLong(UtilizationRow::bookedMinutes).sum();
		long used = rows.stream().mapToLong(UtilizationRow::usedMinutes).sum();
		return new UtilizationReport(from, to, rows,
				new UtilizationTotals(sellable, booked, used, bp(booked, sellable), bp(used, sellable)));
	}

	private Scope scope(UUID businessId, UUID branchId) {
		AccessContext ctx = branchId == null ? access.requireRead(businessId, Permissions.REPORTS_VIEW)
				: access.requireRead(businessId, Permissions.REPORTS_VIEW, branchId);
		if (branchId != null) {
			return new Scope(businessId, Set.of(branchId));
		}
		return new Scope(businessId, ctx.branchFilter());
	}

	private static void range(LocalDate from, LocalDate to, int maxDays) {
		if (from == null) {
			throw ApiException.invalidField("from", "Choose the first day.");
		}
		if (to == null || to.isBefore(from)) {
			throw ApiException.invalidField("to", "Choose a last day on or after the first day.");
		}
		if (ChronoUnit.DAYS.between(from, to) >= maxDays) {
			throw ApiException.invalidField("to", "Choose at most " + maxDays + " days.");
		}
	}

	private static int bp(long part, long whole) {
		return whole == 0 ? 0 : (int) Math.round(part * 10_000.0 / whole);
	}

	/** Which branches a query may read; null means all of the business's branches. */
	private record Scope(UUID businessId, Set<UUID> branches) {

		boolean empty() {
			return branches != null && branches.isEmpty();
		}

		String clause(String column) {
			return branches == null ? "\n" : "\n and " + column + " in (:branches)\n";
		}

		Map<String, Object> params(Map<String, Object> extra) {
			Map<String, Object> all = new HashMap<>(extra);
			all.put("business", businessId);
			if (branches != null) {
				all.put("branches", branches);
			}
			return all;
		}

	}

	private record BranchInfo(UUID id, String name, ZoneId zone) {
	}

	private record Busy(UUID resourceId, Instant startsAt, Instant endsAt, boolean closure, String state) {
	}

	/** Money in centavos. */
	public record CollectionsReport(LocalDate from, LocalDate to, List<CollectionRow> rows, List<MethodTotal> byMethod,
			long collected, long refunded, long net) {
	}

	public record CollectionRow(LocalDate date, UUID branchId, String branchName, String method, int payments,
			long collected, long refunded, long net) {
	}

	public record MethodTotal(String method, long collected, long refunded, long net) {
	}

	public record RentalsReport(LocalDate from, LocalDate to, List<RentalRow> rows, RentalTotals totals) {
	}

	/** {@code total} is the completed bookings' final charges; cancellation fees are not in it. */
	public record RentalRow(LocalDate date, UUID branchId, String branchName, int bookings, long rental, long addOns,
			long discounts, long fees, long corrections, long total, long cancellationFees) {
	}

	public record RentalTotals(int bookings, long rental, long addOns, long discounts, long fees, long corrections,
			long total, long cancellationFees) {
	}

	public record OutstandingReport(Instant asOf, List<BalanceRow> balances, long totalDue,
			List<RefundOwedRow> refundsOwed, long totalOwed) {
	}

	public record BalanceRow(UUID reservationId, String reference, UUID branchId, String branchName, String timeZone,
			String spaceName, String customerName, String state, Instant startsAt, Instant endsAt, long charges,
			long paid, long balance) {
	}

	public record RefundOwedRow(UUID refundId, UUID reservationId, String reference, UUID branchId, String branchName,
			long amount, String state, String reason, Instant requestedAt) {
	}

	public record UtilizationReport(LocalDate from, LocalDate to, List<UtilizationRow> rows,
			UtilizationTotals totals) {
	}

	/** Minutes of section time; ratios in basis points (10,000 = 100%). */
	public record UtilizationRow(LocalDate date, UUID branchId, String branchName, int sections, long sellableMinutes,
			long bookedMinutes, long usedMinutes, int bookedBp, int usedBp) {
	}

	public record UtilizationTotals(long sellableMinutes, long bookedMinutes, long usedMinutes, int bookedBp,
			int usedBp) {
	}

}
