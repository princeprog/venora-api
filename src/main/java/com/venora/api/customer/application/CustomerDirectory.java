package com.venora.api.customer.application;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.application.AccessContext;
import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.customer.domain.Customer;
import com.venora.api.customer.domain.CustomerNote;
import com.venora.api.customer.domain.CustomerNoteRepository;
import com.venora.api.customer.domain.CustomerRepository;
import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.persistence.AdvisoryLocks;

/**
 * The staff's view of guests ({@code customers.manage}): search, a profile with bookings, memberships and notes,
 * corrections, and merging duplicates. Booking history is read with SQL across schemas, like the reports; people
 * limited to some branches see only those branches' bookings.
 */
@Service
public class CustomerDirectory {

	static final int DEFAULT_LIMIT = 50;

	private final CustomerRepository customers;

	private final CustomerNoteRepository notes;

	private final CustomerService service;

	private final MembershipService memberships;

	private final BusinessAccess access;

	private final ActivityRecorder activity;

	private final AdvisoryLocks locks;

	private final JdbcClient jdbc;

	private final Clock clock;

	CustomerDirectory(CustomerRepository customers, CustomerNoteRepository notes, CustomerService service,
			MembershipService memberships, BusinessAccess access, ActivityRecorder activity, AdvisoryLocks locks,
			JdbcClient jdbc, Clock clock) {
		this.customers = customers;
		this.notes = notes;
		this.service = service;
		this.memberships = memberships;
		this.access = access;
		this.activity = activity;
		this.locks = locks;
		this.jdbc = jdbc;
		this.clock = clock;
	}

	/** Guests by name, email or phone, A to Z, a page at a time; merged duplicates are left out. */
	@Transactional(readOnly = true)
	public CustomerPage search(UUID businessId, String query, String cursor, Integer limit) {
		access.requireRead(businessId, Permissions.CUSTOMERS_MANAGE);
		int size = limit == null ? DEFAULT_LIMIT : Math.clamp(limit, 1, 200);
		String q = query == null || query.isBlank() ? null : "%" + query.strip().toLowerCase().replace("%", "") + "%";
		String digits = query == null ? "" : query.replaceAll("\\D", "");
		String[] after = cursor == null || cursor.isBlank() ? null : decode(cursor);
		List<CustomerSummary> rows = jdbc.sql("""
				select c.id, c.name, c.email, c.phone, c.verified_at,
				       (select count(*) from booking.reservations r
				        where r.business_id = c.business_id
				          and (r.customer_id = c.id or r.customer_id in (select m.id from customer.customers m
				                                                          where m.merged_into_id = c.id))
				          and r.state in ('confirmed', 'checked_in', 'completed', 'no_show')) as bookings,
				       (select max(r.starts_at) from booking.reservations r
				        where r.business_id = c.business_id
				          and (r.customer_id = c.id or r.customer_id in (select m.id from customer.customers m
				                                                          where m.merged_into_id = c.id))
				          and r.state in ('checked_in', 'completed')) as last_visit,
				       exists (select 1 from customer.memberships ms where ms.business_id = c.business_id
				               and ms.customer_id = c.id and ms.state = 'active'
				               and (ms.valid_to is null or ms.valid_to >= current_date)) as member
				from customer.customers c
				where c.business_id = :business and c.merged_into_id is null
				  and (cast(:q as text) is null or lower(c.name) like :q or lower(coalesce(c.email, '')) like :q
				       or (:digits <> '' and regexp_replace(coalesce(c.phone, ''), '\\D', '', 'g') like '%' || :digits || '%'))
				  and (cast(:afterName as text) is null or (lower(c.name), c.id) > (:afterName, cast(:afterId as uuid)))
				order by lower(c.name), c.id
				limit :limit
				""")
			.param("business", businessId)
			.param("q", q)
			.param("digits", digits.length() >= 4 ? digits.replaceFirst("^(63|0)", "") : "")
			.param("afterName", after == null ? null : after[0])
			.param("afterId", after == null ? null : after[1])
			.param("limit", size + 1)
			.query((rs, n) -> new CustomerSummary(rs.getObject("id", UUID.class), rs.getString("name"),
					rs.getString("email"), rs.getString("phone"), rs.getTimestamp("verified_at") != null,
					rs.getInt("bookings"),
					rs.getTimestamp("last_visit") == null ? null : rs.getTimestamp("last_visit").toInstant(),
					rs.getBoolean("member")))
			.list();
		String next = null;
		if (rows.size() > size) {
			rows = rows.subList(0, size);
			CustomerSummary last = rows.getLast();
			next = encode(last.name().toLowerCase(), last.id());
		}
		return new CustomerPage(rows, next);
	}

	/** One guest with the records merged into it, their bookings, memberships and the staff's notes. */
	@Transactional(readOnly = true)
	public CustomerProfile profile(UUID businessId, UUID customerId) {
		AccessContext ctx = access.requireRead(businessId, Permissions.CUSTOMERS_MANAGE);
		Customer c = customers.findByIdAndBusinessId(customerId, businessId)
			.orElseThrow(() -> ApiException.notFound("Customer"));
		List<Customer> merged = customers.findByBusinessIdAndMergedIntoId(businessId, c.getId());
		List<UUID> group = new ArrayList<>();
		group.add(c.getId());
		merged.forEach(m -> group.add(m.getId()));
		Set<UUID> branches = ctx.branchFilter();
		List<BookingLine> bookings = jdbc.sql("""
				select r.id, r.reference, r.state, r.source, r.starts_at, r.ends_at, r.total, r.branch_id,
				       s.name as space_name, br.time_zone,
				       coalesce((select sum(p.amount) from payment.payments p where p.reservation_id = r.id), 0)
				       - coalesce((select sum(f.amount) from payment.refunds f
				                   where f.reservation_id = r.id and f.state = 'completed'), 0) as paid
				from booking.reservations r
				join venue.spaces s on s.id = r.space_id
				join business.branches br on br.id = r.branch_id
				where r.business_id = :business and r.customer_id in (:group)
				order by r.starts_at desc
				limit 200
				""")
			.param("business", businessId)
			.param("group", group)
			.query((rs, n) -> new BookingLine(rs.getObject("id", UUID.class), rs.getString("reference"),
					rs.getString("state"), rs.getString("source"), rs.getTimestamp("starts_at").toInstant(),
					rs.getTimestamp("ends_at").toInstant(), rs.getLong("total"), rs.getLong("paid"),
					rs.getObject("branch_id", UUID.class), rs.getString("space_name"), rs.getString("time_zone")))
			.list()
			.stream()
			.filter(b -> branches == null || branches.contains(b.branchId()))
			.toList();
		Map<String, Integer> counts = new LinkedHashMap<>();
		for (String state : List.of("confirmed", "checked_in", "completed", "canceled", "no_show", "expired")) {
			counts.put(state, (int) bookings.stream().filter(b -> b.state().equals(state)).count());
		}
		Map<UUID, String> authors = authorNames(businessId);
		List<NoteView> noteViews = notes.findByBusinessIdAndCustomerIdInOrderByRecordedAtDesc(businessId, group)
			.stream()
			.map(n -> new NoteView(n.getId(), n.getNote(), n.getRecordedAt(),
					authors.getOrDefault(n.getAuthorId(), "Former staff")))
			.toList();
		return new CustomerProfile(c.getId(), c.getName(), c.getEmail(), c.getPhone(), c.getVerifiedAt(),
				c.getCreatedAt(), c.getMergedIntoId(),
				merged.stream()
					.sorted(Comparator.comparing(Customer::getMergedAt))
					.map(m -> new MergedRecord(m.getId(), m.getName(), m.getEmail(), m.getPhone(), m.getMergedAt()))
					.toList(),
				counts, bookings.stream().filter(b -> !"expired".equals(b.state())).mapToLong(BookingLine::paid).sum(),
				memberships.forGroup(businessId, group), noteViews, bookings);
	}

	/**
	 * Staff correct a guest's name or contacts. A contact another guest already has is refused with that guest's
	 * id, so the screen can offer to merge them instead.
	 */
	@Transactional
	public CustomerProfile update(UUID businessId, UUID customerId, CustomerUpdate in) {
		access.require(businessId, Permissions.CUSTOMERS_MANAGE);
		Customer c = active(businessId, customerId, true);
		String name = in.name() == null ? "" : in.name().strip();
		if (name.isEmpty() || name.length() > 120) {
			throw ApiException.invalidField("name", "Enter the guest's name (up to 120 characters).");
		}
		String email = Contacts.email(in.email(), "email");
		String phone = Contacts.phone(in.phone(), "phone");
		if (email == null && phone == null) {
			throw ApiException.invalidField("phone", "Keep an email address or a mobile number.");
		}
		if (email != null) {
			customers.findActiveByEmail(businessId, email)
				.filter(other -> !other.getId().equals(c.getId()))
				.ifPresent(other -> {
					throw contactInUse("email", other);
				});
		}
		if (phone != null) {
			customers.findActiveByPhone(businessId, phone)
				.filter(other -> !other.getId().equals(c.getId()))
				.ifPresent(other -> {
					throw contactInUse("phone", other);
				});
		}
		Map<String, Object> before = details(c);
		c.updateDetails(name, email, phone);
		customers.flush();
		if (!before.equals(details(c))) {
			activity.record(businessId, "customer.updated", "customer", c.getId(), before, details(c), clean(in.reason()));
		}
		return profile(businessId, customerId);
	}

	@Transactional
	public NoteView addNote(UUID businessId, UUID customerId, String note) {
		AccessContext ctx = access.require(businessId, Permissions.CUSTOMERS_MANAGE);
		Customer c = active(businessId, customerId, false);
		String text = note == null ? "" : note.strip();
		if (text.isEmpty() || text.length() > 2000) {
			throw ApiException.invalidField("note", "Write the note (up to 2,000 characters).");
		}
		if (ctx.memberId() == null) {
			throw ApiException.forbidden("Only staff of this business can add notes.");
		}
		CustomerNote saved = notes.save(new CustomerNote(businessId, c.getId(), ctx.memberId(), text, clock.instant()));
		return new NoteView(saved.getId(), saved.getNote(), saved.getRecordedAt(),
				authorNames(businessId).getOrDefault(ctx.memberId(), "Staff"));
	}

	/**
	 * Merges a duplicate into this guest. The duplicate keeps its bookings and history and points here; its missing
	 * contacts move over, and later bookings with them find this guest.
	 */
	@Transactional
	public CustomerProfile merge(UUID businessId, UUID targetId, UUID duplicateId, String reason) {
		AccessContext ctx = access.require(businessId, Permissions.CUSTOMERS_MANAGE);
		if (Objects.equals(targetId, duplicateId) || duplicateId == null) {
			throw ApiException.invalidField("duplicateId", "Choose another guest to merge into this one.");
		}
		String why = clean(reason);
		if (why == null) {
			throw ApiException.invalidField("reason", "Say why these are the same guest.");
		}
		// Lock both in a stable order so two merges of the same pair cannot cross.
		List<UUID> ordered = List.of(targetId, duplicateId).stream().sorted().toList();
		ordered.forEach(id -> locks.lock("customer", id));
		Customer target = active(businessId, targetId, true);
		Customer duplicate = active(businessId, duplicateId, true);
		Instant now = clock.instant();
		Map<String, Object> before = details(target);
		for (Customer earlier : customers.findByBusinessIdAndMergedIntoId(businessId, duplicate.getId())) {
			earlier.repoint(target.getId());
		}
		duplicate.mergeInto(target.getId(), ctx.userId(), now);
		// Flushed first: a contact moves to the surviving record only once the duplicate no longer holds it.
		customers.flush();
		target.addMissing(duplicate.getEmail(), duplicate.getPhone());
		customers.flush();
		Map<String, Object> after = details(target);
		after.put("merged", Map.of("id", duplicate.getId().toString(), "name", duplicate.getName()));
		activity.record(businessId, "customer.merged", "customer", target.getId(), before, after, why);
		return profile(businessId, targetId);
	}

	private Customer active(UUID businessId, UUID customerId, boolean lock) {
		Customer c = (lock ? customers.lockByIdAndBusinessId(customerId, businessId)
				: customers.findByIdAndBusinessId(customerId, businessId))
			.orElseThrow(() -> ApiException.notFound("Customer"));
		if (c.getMergedIntoId() != null) {
			throw new ApiException(org.springframework.http.HttpStatus.CONFLICT, "customer_merged",
					"This guest was merged into another record. Open that one instead.",
					Map.of("customerId", c.getMergedIntoId().toString()));
		}
		return c;
	}

	private Map<UUID, String> authorNames(UUID businessId) {
		Map<UUID, String> names = new LinkedHashMap<>();
		jdbc.sql("""
				select m.id, u.name from access.business_members m join identity.users u on u.id = m.user_id
				where m.business_id = :business
				""")
			.param("business", businessId)
			.query((rs, n) -> names.put(rs.getObject("id", UUID.class), rs.getString("name")))
			.list();
		return names;
	}

	private static ApiException contactInUse(String field, Customer other) {
		return new ApiException(org.springframework.http.HttpStatus.CONFLICT, "contact_in_use",
				"Another guest, " + other.getName() + ", has this " + (field.equals("email") ? "email" : "number")
						+ ". Merge the two records instead.",
				Map.of("field", field, "customerId", other.getId().toString(), "name", other.getName()));
	}

	private static Map<String, Object> details(Customer c) {
		Map<String, Object> map = new LinkedHashMap<>();
		map.put("name", c.getName());
		map.put("email", c.getEmail());
		map.put("phone", c.getPhone());
		return map;
	}

	private static String clean(String value) {
		return value == null || value.isBlank() ? null : value.strip();
	}

	private static String encode(String name, UUID id) {
		return Base64.getUrlEncoder()
			.withoutPadding()
			.encodeToString((name + "\n" + id).getBytes(StandardCharsets.UTF_8));
	}

	private static String[] decode(String cursor) {
		try {
			String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\n", 2);
			UUID.fromString(parts[1]);
			return parts;
		}
		catch (RuntimeException ex) {
			throw ApiException.invalidField("cursor", "This page link is not valid. Start from the first page.");
		}
	}

	public record CustomerUpdate(String name, String email, String phone, String reason) {
	}

	/** {@code bookings} counts confirmed, checked-in, completed and no-show bookings of the guest and duplicates. */
	public record CustomerSummary(UUID id, String name, String email, String phone, boolean verified, int bookings,
			Instant lastVisit, boolean member) {
	}

	public record CustomerPage(List<CustomerSummary> customers, String nextCursor) {
	}

	public record MergedRecord(UUID id, String name, String email, String phone, Instant mergedAt) {
	}

	public record NoteView(UUID id, String note, Instant recordedAt, String authorName) {
	}

	/** {@code paid}: verified payments less completed refunds, in centavos. */
	public record BookingLine(UUID id, String reference, String state, String source, Instant startsAt, Instant endsAt,
			long total, long paid, UUID branchId, String spaceName, String timeZone) {
	}

	/** {@code mergedIntoId} is set when this record is a merged duplicate (read-only then). */
	public record CustomerProfile(UUID id, String name, String email, String phone, Instant verifiedAt,
			Instant createdAt, UUID mergedIntoId, List<MergedRecord> merged, Map<String, Integer> counts, long paid,
			List<MembershipService.MembershipView> memberships, List<NoteView> notes, List<BookingLine> bookings) {
	}

}
