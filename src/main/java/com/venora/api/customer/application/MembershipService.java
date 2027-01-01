package com.venora.api.customer.application;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.application.AccessContext;
import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.customer.domain.Customer;
import com.venora.api.customer.domain.CustomerRepository;
import com.venora.api.customer.domain.Membership;
import com.venora.api.customer.domain.MembershipRepository;
import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.shared.error.ApiException;

/**
 * Memberships give a guest a discount on court rental on the dates they cover. Owners and managers
 * ({@code venue.manage}) grant and cancel them; anyone who manages customers can see them. A membership is never
 * deleted: canceling keeps it with the reason.
 */
@Service
public class MembershipService {

	private final MembershipRepository memberships;

	private final CustomerRepository customers;

	private final CustomerService customerService;

	private final BusinessAccess access;

	private final ActivityRecorder activity;

	private final Clock clock;

	MembershipService(MembershipRepository memberships, CustomerRepository customers, CustomerService customerService,
			BusinessAccess access, ActivityRecorder activity, Clock clock) {
		this.memberships = memberships;
		this.customers = customers;
		this.customerService = customerService;
		this.access = access;
		this.activity = activity;
		this.clock = clock;
	}

	@Transactional
	public MembershipView create(UUID businessId, UUID customerId, MembershipInput in) {
		AccessContext ctx = access.require(businessId, Permissions.VENUE_MANAGE);
		Customer customer = customers.findByIdAndBusinessId(customerId, businessId)
			.orElseThrow(() -> ApiException.notFound("Customer"));
		if (customer.getMergedIntoId() != null) {
			throw ApiException.conflict("customer_merged",
					"This guest was merged into another record. Add the membership there.");
		}
		String name = in.name() == null ? "" : in.name().strip();
		if (name.isEmpty() || name.length() > 80) {
			throw ApiException.invalidField("name", "Name the membership (up to 80 characters).");
		}
		if (in.validFrom() == null) {
			throw ApiException.invalidField("validFrom", "Choose the first day it covers.");
		}
		if (in.validTo() != null && in.validTo().isBefore(in.validFrom())) {
			throw ApiException.invalidField("validTo", "The last day cannot be before the first day.");
		}
		if (in.discountBps() == null || in.discountBps() < 1 || in.discountBps() > 10_000) {
			throw ApiException.invalidField("discountBps", "Enter a discount from 0.01% to 100%.");
		}
		Membership m = memberships.save(new Membership(businessId, customer.getId(), name, in.validFrom(), in.validTo(),
				in.discountBps(), ctx.userId()));
		memberships.flush();
		activity.record(businessId, "membership.created", "membership", m.getId(), null, describe(m), null);
		return view(m);
	}

	@Transactional
	public MembershipView cancel(UUID businessId, UUID membershipId, String reason) {
		access.require(businessId, Permissions.VENUE_MANAGE);
		String why = reason == null || reason.isBlank() ? null : reason.strip();
		if (why == null) {
			throw ApiException.invalidField("reason", "Say why the membership ends.");
		}
		Membership m = memberships.findByIdAndBusinessId(membershipId, businessId)
			.orElseThrow(() -> ApiException.notFound("Membership"));
		Map<String, Object> before = describe(m);
		m.cancel(why, clock.instant());
		memberships.flush();
		activity.record(businessId, "membership.canceled", "membership", m.getId(), before, describe(m), why);
		return view(m);
	}

	/** Every membership of the business, newest first, with the guest's name; {@code state} filters. */
	@Transactional(readOnly = true)
	public List<MembershipView> list(UUID businessId, String state) {
		access.requireRead(businessId, Permissions.CUSTOMERS_MANAGE);
		Membership.State filter = null;
		if (state != null && !state.isBlank()) {
			try {
				filter = Membership.State.valueOf(state.strip().toUpperCase());
			}
			catch (IllegalArgumentException ex) {
				throw ApiException.invalidField("state", "Use active or canceled.");
			}
		}
		List<Membership> rows = memberships.list(businessId, filter);
		Map<UUID, CustomerService.CustomerView> names = customerService.byIds(businessId,
				rows.stream().map(Membership::getCustomerId).distinct().toList());
		return rows.stream().map(m -> {
			CustomerService.CustomerView c = names.get(m.getCustomerId());
			return view(m, c == null ? null : c.name());
		}).toList();
	}

	/** The memberships of a guest and the records merged into it. Callers check access. */
	@Transactional(readOnly = true)
	public List<MembershipView> forGroup(UUID businessId, Collection<UUID> customerIds) {
		return memberships.findByBusinessIdAndCustomerIdInOrderByValidFromDesc(businessId, customerIds)
			.stream()
			.map(this::view)
			.toList();
	}

	/**
	 * The largest discount among the guest's memberships valid on {@code date} (the branch's date of the booking).
	 * Callers check access.
	 */
	@Transactional(readOnly = true)
	public Optional<MembershipDiscount> bestFor(UUID businessId, UUID customerId, LocalDate date) {
		List<UUID> group = customerService.groupIds(businessId, customerService.surviving(businessId, customerId));
		return memberships.findByBusinessIdAndCustomerIdInOrderByValidFromDesc(businessId, group)
			.stream()
			.filter(m -> m.validOn(date))
			.max(Comparator.comparingInt(Membership::getDiscountBps))
			.map(m -> new MembershipDiscount(m.getId(), m.getName(), m.getDiscountBps()));
	}

	private MembershipView view(Membership m) {
		return view(m, null);
	}

	private MembershipView view(Membership m, String customerName) {
		LocalDate today = LocalDate.now(clock.withZone(java.time.ZoneId.of("Asia/Manila")));
		return new MembershipView(m.getId(), m.getCustomerId(), customerName, m.getName(), m.getValidFrom(),
				m.getValidTo(), m.getDiscountBps(), m.getState().value(), m.validOn(today), m.getCanceledAt(),
				m.getCancelReason(), m.getCreatedAt());
	}

	private static Map<String, Object> describe(Membership m) {
		Map<String, Object> map = new LinkedHashMap<>();
		map.put("customerId", m.getCustomerId().toString());
		map.put("name", m.getName());
		map.put("validFrom", m.getValidFrom().toString());
		map.put("validTo", m.getValidTo() == null ? null : m.getValidTo().toString());
		map.put("discountBps", m.getDiscountBps());
		map.put("state", m.getState().value());
		return map;
	}

	public record MembershipInput(String name, LocalDate validFrom, LocalDate validTo, Integer discountBps) {
	}

	public record MembershipDiscount(UUID membershipId, String name, int discountBps) {
	}

	/**
	 * {@code current}: valid today in the Philippines; a booking uses the branch's date of play instead.
	 * {@code customerName} is set in the business-wide list.
	 */
	public record MembershipView(UUID id, UUID customerId, String customerName, String name, LocalDate validFrom,
			LocalDate validTo, int discountBps, String state, boolean current, java.time.Instant canceledAt,
			String cancelReason, java.time.Instant createdAt) {
	}

}
