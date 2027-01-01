package com.venora.api.reporting.application;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.application.AccessContext;
import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.shared.error.ApiException;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The business's audit trail, newest first: every recorded action (with its old and new values and reason) and
 * every booking state change. Needs {@code reports.view}. A person assigned to some branches sees only entries about
 * records at those branches; business-wide entries (roles, members, subscription) need access to every branch.
 */
@Service
public class ActivityHistory {

	private static final int DEFAULT_LIMIT = 50;

	private static final int MAX_LIMIT = 200;

	private static final Pattern KIND = Pattern.compile("[a-z_]{1,40}");

	private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
	};

	private final JdbcClient jdbc;

	private final BusinessAccess access;

	private final JsonMapper json;

	ActivityHistory(JdbcClient jdbc, BusinessAccess access, JsonMapper json) {
		this.jdbc = jdbc;
		this.access = access;
		this.json = json;
	}

	@Transactional(readOnly = true)
	public ActivityPage list(UUID businessId, ActivityQuery query) {
		AccessContext ctx = access.requireRead(businessId, Permissions.REPORTS_VIEW);
		int limit = query.limit() == null ? DEFAULT_LIMIT : query.limit();
		if (limit < 1 || limit > MAX_LIMIT) {
			throw ApiException.invalidField("limit", "Choose between 1 and " + MAX_LIMIT + " entries.");
		}
		if (query.subjectKind() != null && !KIND.matcher(query.subjectKind()).matches()) {
			throw ApiException.invalidField("subjectKind", "Unknown kind of record.");
		}
		Map<String, Object> params = new HashMap<>();
		params.put("business", businessId);
		params.put("limit", limit + 1);
		StringBuilder where = new StringBuilder("where true\n");
		if (query.subjectKind() != null) {
			where.append(" and x.subject_kind = :kind\n");
			params.put("kind", query.subjectKind());
		}
		if (query.subjectId() != null) {
			where.append(" and x.subject_id = :subject\n");
			params.put("subject", query.subjectId());
		}
		if (query.actorId() != null) {
			where.append(" and x.actor_id = :actor\n");
			params.put("actor", query.actorId());
		}
		if (ctx.branchFilter() != null) {
			if (ctx.branchFilter().isEmpty()) {
				return new ActivityPage(List.of(), null);
			}
			where.append(" and x.branch_id in (:branches)\n");
			params.put("branches", ctx.branchFilter());
		}
		if (query.cursor() != null) {
			Cursor c = Cursor.parse(query.cursor());
			where.append(" and (x.at, x.id) < (:cursorAt, :cursorId)\n");
			params.put("cursorAt", Timestamp.from(c.at()));
			params.put("cursorId", c.id());
		}
		List<ActivityEntry> entries = jdbc.sql("""
				with x as (
				    select a.id, a.occurred_at as at, a.action, a.subject_kind, a.subject_id, a.actor_id,
				           a.case_id is not null as via_support, a.before::text as before, a.after::text as after,
				           a.reason, 'staff' as source,
				           case a.subject_kind
				               when 'reservation' then (select branch_id from booking.reservations where id = a.subject_id)
				               when 'refund' then (select branch_id from payment.refunds where id = a.subject_id)
				               when 'register_shift' then (select branch_id from payment.register_shifts
				                                           where id = a.subject_id)
				               when 'blocked_schedule' then (select branch_id from booking.blocked_schedules
				                                             where id = a.subject_id)
				               when 'space' then (select branch_id from venue.spaces where id = a.subject_id)
				               when 'waitlist_entry' then (select branch_id from booking.waitlist_entries
				                                           where id = a.subject_id)
				               when 'reservation_series' then (select branch_id from booking.reservation_series
				                                               where id = a.subject_id)
				               when 'branch' then a.subject_id
				           end as branch_id
				    from platform.activity_logs a
				    where a.business_id = :business
				    union all
				    select e.id, e.event_time, 'booking.' || e.new_state, 'reservation', e.reservation_id, e.actor_id,
				           false,
				           case when e.old_state is null then null else json_build_object('state', e.old_state)::text end,
				           json_build_object('state', e.new_state)::text, e.reason, e.source, r.branch_id
				    from booking.reservation_events e
				    join booking.reservations r on r.id = e.reservation_id
				    where e.business_id = :business
				)
				select x.*, u.name as actor_name, res.reference
				from x
				left join identity.users u on u.id = x.actor_id
				left join booking.reservations res on x.subject_kind = 'reservation' and res.id = x.subject_id
				""" + where + """
				order by x.at desc, x.id desc
				limit :limit
				""")
			.params(params)
			.query((rs, i) -> new ActivityEntry(rs.getObject("id", UUID.class), rs.getTimestamp("at").toInstant(),
					rs.getString("action"), rs.getString("subject_kind"), rs.getObject("subject_id", UUID.class),
					rs.getString("reference"), rs.getObject("branch_id", UUID.class),
					rs.getObject("actor_id", UUID.class), actorName(rs.getString("actor_name"),
							rs.getString("source"), rs.getObject("actor_id") != null, rs.getBoolean("via_support")),
					rs.getString("source"), rs.getBoolean("via_support"), parse(rs.getString("before")),
					parse(rs.getString("after")), rs.getString("reason")))
			.list();
		String next = null;
		if (entries.size() > limit) {
			entries = entries.subList(0, limit);
			ActivityEntry last = entries.getLast();
			next = new Cursor(last.at(), last.id()).encode();
		}
		return new ActivityPage(List.copyOf(entries), next);
	}

	private Map<String, Object> parse(String text) {
		return text == null ? null : json.readValue(text, MAP);
	}

	private static String actorName(String name, String source, boolean hasActor, boolean viaSupport) {
		if (name != null) {
			return viaSupport ? name + " (Venora support)" : name;
		}
		if (hasActor) {
			return "Former user";
		}
		return switch (source) {
			case "guest" -> "Guest";
			case "system" -> "Venora";
			case "admin" -> "Venora support";
			default -> "Venora";
		};
	}

	private record Cursor(Instant at, UUID id) {

		String encode() {
			return Base64.getUrlEncoder()
				.withoutPadding()
				.encodeToString((at.getEpochSecond() + "." + at.getNano() + "." + id).getBytes(StandardCharsets.UTF_8));
		}

		static Cursor parse(String text) {
			try {
				String[] parts = new String(Base64.getUrlDecoder().decode(text), StandardCharsets.UTF_8).split("\\.",
						3);
				return new Cursor(Instant.ofEpochSecond(Long.parseLong(parts[0]), Long.parseLong(parts[1])),
						UUID.fromString(parts[2]));
			}
			catch (RuntimeException ex) {
				throw ApiException.invalidField("cursor", "This page link is not valid. Start from the newest.");
			}
		}

	}

	/** Filters are optional; {@code cursor} comes from the previous page's {@code nextCursor}. */
	public record ActivityQuery(String subjectKind, UUID subjectId, UUID actorId, String cursor, Integer limit) {
	}

	public record ActivityPage(List<ActivityEntry> entries, String nextCursor) {
	}

	/**
	 * {@code source} is who made a booking change (guest, staff, system, admin). {@code reference} is set for
	 * bookings. {@code before} and {@code after} hold only the values that changed.
	 */
	public record ActivityEntry(UUID id, Instant at, String action, String subjectKind, UUID subjectId,
			String reference, UUID branchId, UUID actorId, String actorName, String source, boolean viaSupport,
			Map<String, Object> before, Map<String, Object> after, String reason) {
	}

}
