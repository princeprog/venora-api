package com.venora.api.reporting.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.billing.application.PlanLimits;
import com.venora.api.billing.application.SubscriptionService;
import com.venora.api.reporting.application.ReportService.Scope;
import com.venora.api.shared.error.ApiException;

/**
 * Release 2 detailed reports (advanced analytics, Professional and Business plans): cancellations and the time
 * recovered after them, bookings by sales channel, and the refund workflow. Same access rules as the basic reports;
 * dates are local to each branch and money is centavos.
 */
@Service
public class DetailedReports {

	private final JdbcClient jdbc;

	private final ReportService reports;

	private final SubscriptionService subscriptions;

	DetailedReports(JdbcClient jdbc, ReportService reports, SubscriptionService subscriptions) {
		this.jdbc = jdbc;
		this.reports = reports;
		this.subscriptions = subscriptions;
	}

	/**
	 * Canceled and no-show bookings by the day they were to be played. Recovered time is the part of each booking's
	 * time that other bookings made after the cancellation took on a shared section (counted once when several
	 * bookings fill it).
	 */
	@Transactional(readOnly = true)
	public CancellationsReport cancellations(UUID businessId, UUID branchId, LocalDate from, LocalDate to) {
		Scope scope = scope(businessId, branchId, from, to);
		List<CancellationRow> rows = scope.empty() ? List.of() : jdbc.sql("""
				select r.id, r.reference, r.branch_id, br.name as branch_name, br.time_zone, s.name as space_name,
				       r.source, r.state, r.starts_at, r.ends_at, r.total,
				       ev.at as canceled_at, ev.source as canceled_by, ev.reason,
				       coalesce(fee.amount, 0) as fees_kept, coalesce(ref.amount, 0) as refunded,
				       rec.refs as recovered_by,
				       coalesce((select sum(extract(epoch from upper(x) - lower(x))) from unnest(rec.covered) x), 0)
				           / 60 as recovered_minutes
				from booking.reservations r
				join business.branches br on br.id = r.branch_id
				join venue.spaces s on s.id = r.space_id
				left join lateral (
				    select e.event_time as at, e.source, e.reason from booking.reservation_events e
				    where e.reservation_id = r.id and e.new_state = r.state
				    order by e.event_time desc limit 1
				) ev on true
				left join lateral (
				    select sum(amount) as amount from payment.adjustments
				    where reservation_id = r.id and kind = 'fee'
				) fee on true
				left join lateral (
				    select sum(amount) as amount from payment.refunds
				    where reservation_id = r.id and state = 'completed'
				) ref on true
				left join lateral (
				    select array_agg(r2.reference order by r2.starts_at) as refs,
				           range_agg(tstzrange(greatest(r2.starts_at, r.starts_at), least(r2.ends_at, r.ends_at),
				                               '[)')) as covered
				    from booking.reservations r2
				    where r2.business_id = r.business_id and r2.id <> r.id
				      and r2.state in ('confirmed', 'checked_in', 'completed')
				      and r2.checked_terms_at >= ev.at
				      and r2.starts_at < r.ends_at and r2.ends_at > r.starts_at
				      and exists (select 1 from booking.allocations a1
				                  join booking.allocations a2 on a2.resource_id = a1.resource_id
				                  where a1.reservation_id = r.id and a2.reservation_id = r2.id)
				) rec on true
				where r.business_id = :business and r.state in ('canceled', 'no_show')
				  and (r.starts_at at time zone br.time_zone)::date between :from and :to
				""" + scope.clause("r.branch_id") + """
				order by r.starts_at, r.reference
				""")
			.params(scope.params(Map.of("from", from, "to", to)))
			.query((rs, i) -> {
				Instant startsAt = rs.getTimestamp("starts_at").toInstant();
				Instant endsAt = rs.getTimestamp("ends_at").toInstant();
				Instant canceledAt = rs.getTimestamp("canceled_at") == null ? null
						: rs.getTimestamp("canceled_at").toInstant();
				java.sql.Array refs = rs.getArray("recovered_by");
				List<String> recoveredBy = refs == null ? List.of() : Arrays.asList((String[]) refs.getArray());
				long minutes = java.time.Duration.between(startsAt, endsAt).toMinutes();
				String state = rs.getString("state");
				Long noticeHours = canceledAt == null || "no_show".equals(state) ? null
						: Math.max(0, java.time.Duration.between(canceledAt, startsAt).toHours());
				return new CancellationRow(rs.getObject("id", UUID.class), rs.getString("reference"),
						rs.getObject("branch_id", UUID.class), rs.getString("branch_name"), rs.getString("time_zone"),
						rs.getString("space_name"), rs.getString("source"), state, startsAt, endsAt, canceledAt,
						rs.getString("canceled_by"), rs.getString("reason"), noticeHours, minutes,
						rs.getLong("total"), rs.getLong("fees_kept"), rs.getLong("refunded"),
						Math.min(minutes, Math.round(rs.getDouble("recovered_minutes"))), recoveredBy);
			})
			.list();
		Map<String, long[]> byDay = new TreeMap<>();
		Map<String, CancellationDay> days = new TreeMap<>();
		for (CancellationRow r : rows) {
			LocalDate day = r.startsAt().atZone(java.time.ZoneId.of(r.timeZone())).toLocalDate();
			String key = day + "|" + r.branchName() + "|" + r.branchId();
			long[] t = byDay.computeIfAbsent(key, k -> new long[7]);
			t["no_show".equals(r.state()) ? 1 : 0]++;
			t[2] += r.minutes();
			t[3] += r.recoveredMinutes();
			t[4] += r.value();
			t[5] += r.feesKept();
			t[6] += r.refunded();
			days.put(key, new CancellationDay(day, r.branchId(), r.branchName(), (int) t[0], (int) t[1], t[2], t[3],
					ReportService.bp(t[3], t[2]), t[4], t[5], t[6]));
		}
		Map<String, Integer> byCanceller = new TreeMap<>();
		rows.stream()
			.filter(r -> "canceled".equals(r.state()))
			.forEach(r -> byCanceller.merge(r.canceledBy() == null ? "unknown" : r.canceledBy(), 1, Integer::sum));
		long lost = rows.stream().mapToLong(CancellationRow::minutes).sum();
		long recovered = rows.stream().mapToLong(CancellationRow::recoveredMinutes).sum();
		return new CancellationsReport(from, to, List.copyOf(days.values()), rows,
				new CancellationTotals((int) rows.stream().filter(r -> "canceled".equals(r.state())).count(),
						(int) rows.stream().filter(r -> "no_show".equals(r.state())).count(), lost, recovered,
						ReportService.bp(recovered, lost), rows.stream().mapToLong(CancellationRow::value).sum(),
						rows.stream().mapToLong(CancellationRow::feesKept).sum(),
						rows.stream().mapToLong(CancellationRow::refunded).sum(), byCanceller));
	}

	/**
	 * Bookings by sales channel and the day they were to be played. Booked counts confirmed, checked-in and
	 * completed bookings; lost counts canceled and no-show ones; expired counts holds that were never paid.
	 */
	@Transactional(readOnly = true)
	public SourcesReport sources(UUID businessId, UUID branchId, LocalDate from, LocalDate to) {
		Scope scope = scope(businessId, branchId, from, to);
		List<SourceRow> rows = scope.empty() ? List.of() : jdbc.sql("""
				select (r.starts_at at time zone br.time_zone)::date as day, br.id as branch_id,
				       br.name as branch_name, r.source,
				       count(*) filter (where r.state in ('confirmed', 'checked_in', 'completed')) as booked,
				       coalesce(sum(extract(epoch from r.ends_at - r.starts_at) / 60)
				           filter (where r.state in ('confirmed', 'checked_in', 'completed')), 0) as minutes,
				       coalesce(sum(r.total) filter (where r.state in ('confirmed', 'checked_in', 'completed')), 0)
				           as value,
				       count(*) filter (where r.state in ('canceled', 'no_show')) as lost,
				       count(*) filter (where r.state = 'expired') as expired
				from booking.reservations r
				join business.branches br on br.id = r.branch_id
				where r.business_id = :business
				  and r.state in ('confirmed', 'checked_in', 'completed', 'canceled', 'no_show', 'expired')
				  and (r.starts_at at time zone br.time_zone)::date between :from and :to
				""" + scope.clause("r.branch_id") + """
				group by 1, 2, 3, 4
				order by 1, 3, 4
				""")
			.params(scope.params(Map.of("from", from, "to", to)))
			.query((rs, i) -> new SourceRow(rs.getObject("day", LocalDate.class), rs.getObject("branch_id", UUID.class),
					rs.getString("branch_name"), rs.getString("source"), rs.getInt("booked"),
					Math.round(rs.getDouble("minutes")), rs.getLong("value"), rs.getInt("lost"), rs.getInt("expired")))
			.list();
		Map<String, long[]> bySource = new LinkedHashMap<>();
		for (String source : SOURCES) {
			bySource.put(source, new long[5]);
		}
		for (SourceRow r : rows) {
			long[] t = bySource.computeIfAbsent(r.source(), k -> new long[5]);
			t[0] += r.booked();
			t[1] += r.minutes();
			t[2] += r.value();
			t[3] += r.lost();
			t[4] += r.expired();
		}
		long booked = bySource.values().stream().mapToLong(t -> t[0]).sum();
		long value = bySource.values().stream().mapToLong(t -> t[2]).sum();
		List<SourceTotal> totals = new ArrayList<>();
		bySource.forEach((source, t) -> totals.add(new SourceTotal(source, (int) t[0], t[1], t[2], (int) t[3],
				(int) t[4], ReportService.bp(t[0], booked), ReportService.bp(t[2], value))));
		return new SourcesReport(from, to, rows, totals, (int) booked, value);
	}

	/** Refunds by the day they were requested, with how each one moved through approval and payout. */
	@Transactional(readOnly = true)
	public RefundsReport refunds(UUID businessId, UUID branchId, LocalDate from, LocalDate to) {
		Scope scope = scope(businessId, branchId, from, to);
		List<RefundRow> rows = scope.empty() ? List.of() : jdbc.sql("""
				select f.id, r.reference, f.branch_id, br.name as branch_name, br.time_zone, p.method, f.amount,
				       f.state, f.reason, f.decision_note, f.requested_at, f.approved_at, f.processed_at
				from payment.refunds f
				join booking.reservations r on r.id = f.reservation_id
				join payment.payments p on p.id = f.payment_id
				join business.branches br on br.id = f.branch_id
				where f.business_id = :business
				  and (f.requested_at at time zone br.time_zone)::date between :from and :to
				""" + scope.clause("f.branch_id") + """
				order by f.requested_at, f.id
				""")
			.params(scope.params(Map.of("from", from, "to", to)))
			.query((rs, i) -> {
				Instant requested = rs.getTimestamp("requested_at").toInstant();
				Instant processed = rs.getTimestamp("processed_at") == null ? null
						: rs.getTimestamp("processed_at").toInstant();
				String state = rs.getString("state");
				Long hours = processed == null || !"completed".equals(state) ? null
						: java.time.Duration.between(requested, processed).toHours();
				return new RefundRow(rs.getObject("id", UUID.class), rs.getString("reference"),
						rs.getObject("branch_id", UUID.class), rs.getString("branch_name"), rs.getString("time_zone"),
						rs.getString("method"), rs.getLong("amount"), state, rs.getString("reason"),
						rs.getString("decision_note"), requested,
						rs.getTimestamp("approved_at") == null ? null : rs.getTimestamp("approved_at").toInstant(),
						processed, hours);
			})
			.list();
		Map<String, long[]> states = new LinkedHashMap<>();
		for (String state : REFUND_STATES) {
			states.put(state, new long[2]);
		}
		rows.forEach(r -> {
			long[] t = states.computeIfAbsent(r.state(), k -> new long[2]);
			t[0]++;
			t[1] += r.amount();
		});
		List<RefundStateTotal> byState = new ArrayList<>();
		states.forEach((state, t) -> byState.add(new RefundStateTotal(state, (int) t[0], t[1])));
		List<Long> times = rows.stream().map(RefundRow::hoursToComplete).filter(h -> h != null).sorted().toList();
		Long median = times.isEmpty() ? null : times.get((times.size() - 1) / 2);
		return new RefundsReport(from, to, rows, byState, rows.stream().mapToLong(RefundRow::amount).sum(), median);
	}

	private Scope scope(UUID businessId, UUID branchId, LocalDate from, LocalDate to) {
		Scope scope = reports.scope(businessId, branchId);
		ReportService.range(from, to, ReportService.MAX_DAYS);
		if (!subscriptions.limitsFor(businessId).allows(PlanLimits.ADVANCED_ANALYTICS)) {
			throw ApiException.conflict("plan_feature_required",
					"Detailed reports come with the Professional and Business plans.");
		}
		return scope;
	}

	private static final List<String> SOURCES = List.of("online", "walk_in", "phone", "waitlist", "series", "play");

	private static final List<String> REFUND_STATES = List.of("pending", "approved", "completed", "failed",
			"rejected");

	/** Money in centavos; ratios in basis points. {@code days} sums {@code rows} by day and branch. */
	public record CancellationsReport(LocalDate from, LocalDate to, List<CancellationDay> days,
			List<CancellationRow> rows, CancellationTotals totals) {
	}

	public record CancellationDay(LocalDate date, UUID branchId, String branchName, int canceled, int noShows,
			long lostMinutes, long recoveredMinutes, int recoveredBp, long value, long feesKept, long refunded) {
	}

	/**
	 * One canceled or no-show booking. {@code canceledBy} is who made the change (guest, staff or system);
	 * {@code noticeHours} is how long before the start it was canceled; {@code value} is the booking's total.
	 */
	public record CancellationRow(UUID reservationId, String reference, UUID branchId, String branchName,
			String timeZone, String spaceName, String source, String state, Instant startsAt, Instant endsAt,
			Instant canceledAt, String canceledBy, String reason, Long noticeHours, long minutes, long value,
			long feesKept, long refunded, long recoveredMinutes, List<String> recoveredBy) {
	}

	public record CancellationTotals(int canceled, int noShows, long lostMinutes, long recoveredMinutes,
			int recoveredBp, long value, long feesKept, long refunded, Map<String, Integer> canceledBy) {
	}

	public record SourcesReport(LocalDate from, LocalDate to, List<SourceRow> rows, List<SourceTotal> bySource,
			int booked, long value) {
	}

	public record SourceRow(LocalDate date, UUID branchId, String branchName, String source, int booked,
			long minutes, long value, int lost, int expired) {
	}

	/** {@code bookedBp} and {@code valueBp} are this channel's share of all booked bookings and their value. */
	public record SourceTotal(String source, int booked, long minutes, long value, int lost, int expired,
			int bookedBp, int valueBp) {
	}

	/** {@code medianHoursToComplete} covers completed refunds only. */
	public record RefundsReport(LocalDate from, LocalDate to, List<RefundRow> rows, List<RefundStateTotal> byState,
			long requested, Long medianHoursToComplete) {
	}

	public record RefundRow(UUID refundId, String reference, UUID branchId, String branchName, String timeZone,
			String method, long amount, String state, String reason, String decisionNote, Instant requestedAt,
			Instant decidedAt, Instant processedAt, Long hoursToComplete) {
	}

	public record RefundStateTotal(String state, int count, long amount) {
	}

}
