package com.venora.api.customer.application;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.application.AccessContext;
import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.customer.domain.Voucher;
import com.venora.api.customer.domain.VoucherRedemption;
import com.venora.api.customer.domain.VoucherRedemptionRepository;
import com.venora.api.customer.domain.VoucherRepository;
import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.persistence.AdvisoryLocks;

/**
 * Discount codes on court rental. Owners and managers ({@code venue.manage}) create and change them; a code is
 * switched off, never deleted. A booking holds a use at checkout, the use counts once the booking is confirmed, and
 * goes back when the hold expires or the booking is canceled before it was confirmed. Held and counted uses both
 * count toward the limits, under one lock per code, so two guests cannot take the last use together.
 */
@Service
public class VoucherService {

	private final VoucherRepository vouchers;

	private final VoucherRedemptionRepository redemptions;

	private final CustomerService customers;

	private final BusinessAccess access;

	private final ActivityRecorder activity;

	private final AdvisoryLocks locks;

	private final Clock clock;

	VoucherService(VoucherRepository vouchers, VoucherRedemptionRepository redemptions, CustomerService customers,
			BusinessAccess access, ActivityRecorder activity, AdvisoryLocks locks, Clock clock) {
		this.vouchers = vouchers;
		this.redemptions = redemptions;
		this.customers = customers;
		this.access = access;
		this.activity = activity;
		this.locks = locks;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public List<VoucherView> list(UUID businessId) {
		access.requireRead(businessId, Permissions.VENUE_MANAGE);
		return vouchers.findByBusinessIdOrderByCreatedAtDesc(businessId).stream().map(this::view).toList();
	}

	@Transactional(readOnly = true)
	public VoucherDetail get(UUID businessId, UUID voucherId) {
		access.requireRead(businessId, Permissions.VENUE_MANAGE);
		Voucher v = load(businessId, voucherId);
		List<VoucherRedemption> uses = redemptions.findByVoucherIdOrderByCreatedAtDesc(v.getId());
		Map<UUID, CustomerService.CustomerView> names = customers.byIds(businessId,
				uses.stream().map(VoucherRedemption::getCustomerId).distinct().toList());
		return new VoucherDetail(view(v), uses.stream().map(u -> {
			CustomerService.CustomerView c = names.get(u.getCustomerId());
			return new RedemptionView(u.getId(), u.getReservationId(), u.getCustomerId(), c == null ? null : c.name(),
					u.getDiscount(), u.getState().value(), u.getCreatedAt(), u.getUsedAt(), u.getReleasedAt());
		}).toList());
	}

	@Transactional
	public VoucherView create(UUID businessId, VoucherInput in) {
		AccessContext ctx = access.require(businessId, Permissions.VENUE_MANAGE);
		String code = normalizeCode(in.code());
		if (code == null || !code.matches("[A-Z0-9-]{3,32}")) {
			throw ApiException.invalidField("code", "Use 3 to 32 letters, digits or dashes.");
		}
		Voucher.Kind kind;
		try {
			kind = Voucher.Kind.valueOf(String.valueOf(in.kind()).toUpperCase(Locale.ROOT));
		}
		catch (IllegalArgumentException ex) {
			throw ApiException.invalidField("kind", "Choose percent or amount.");
		}
		if (in.value() == null || in.value() < 1 || (kind == Voucher.Kind.PERCENT && in.value() > 10_000)) {
			throw ApiException.invalidField("value", kind == Voucher.Kind.PERCENT
					? "Enter a discount from 0.01% to 100%." : "Enter an amount above zero.");
		}
		Instant starts = in.startsAt() == null ? clock.instant() : in.startsAt();
		checkWindow(starts, in.endsAt());
		checkLimits(in.maxUses(), in.perGuest());
		if (vouchers.findByBusinessIdAndCode(businessId, code).isPresent()) {
			throw ApiException.conflict("code_taken", "Another voucher already uses " + code + ".");
		}
		Voucher v;
		try {
			v = vouchers.saveAndFlush(new Voucher(businessId, code, clean(in.description()), kind, in.value(), starts,
					in.endsAt(), in.maxUses(), in.perGuest(), ctx.userId()));
		}
		catch (DataIntegrityViolationException ex) {
			throw ApiException.conflict("code_taken", "Another voucher already uses " + code + ".");
		}
		activity.record(businessId, "voucher.created", "voucher", v.getId(), null, describe(v), null);
		return view(v);
	}

	/** Changes the description, end, limits or whether the code works. The code, kind and value never change. */
	@Transactional
	public VoucherView update(UUID businessId, UUID voucherId, VoucherChange in) {
		access.require(businessId, Permissions.VENUE_MANAGE);
		Voucher v = load(businessId, voucherId);
		Instant ends = in.endsAt() == null ? v.getEndsAt() : in.endsAt();
		checkWindow(v.getStartsAt(), ends);
		checkLimits(in.maxUses(), in.perGuest());
		Map<String, Object> before = describe(v);
		v.update(clean(in.description()), ends, in.maxUses(), in.perGuest(),
				in.active() == null ? v.isActive() : in.active());
		vouchers.flush();
		if (!before.equals(describe(v))) {
			activity.record(businessId, "voucher.updated", "voucher", v.getId(), before, describe(v), null);
		}
		return view(v);
	}

	/**
	 * The voucher a guest typed, checked for a quote at {@code at}. {@code customerIds} is the guest's group when
	 * known, for the per-guest limit; otherwise that limit is checked when the booking is held. Callers check access.
	 * Returns field errors on {@code voucherCode}, because the guest can fix them.
	 */
	@Transactional(readOnly = true)
	public VoucherOffer usable(UUID businessId, String code, List<UUID> customerIds, Instant at) {
		String normalized = normalizeCode(code);
		Voucher v = Optional.ofNullable(normalized)
			.flatMap(c -> vouchers.findByBusinessIdAndCode(businessId, c))
			.filter(Voucher::isActive)
			.orElseThrow(() -> ApiException.invalidField("voucherCode", "This code is not valid here."));
		if (at.isBefore(v.getStartsAt())) {
			throw ApiException.invalidField("voucherCode", "This code is not open yet.");
		}
		if (!at.isBefore(v.getEndsAt())) {
			throw ApiException.invalidField("voucherCode", "This code has expired.");
		}
		if (v.getMaxUses() != null && redemptions.countCounting(v.getId()) >= v.getMaxUses()) {
			throw ApiException.invalidField("voucherCode", "This code has been used up.");
		}
		if (customerIds != null && !customerIds.isEmpty() && v.getPerGuest() != null
				&& redemptions.countCountingFor(v.getId(), customerIds) >= v.getPerGuest()) {
			throw ApiException.invalidField("voucherCode", "You have already used this code.");
		}
		return new VoucherOffer(v.getId(), v.getCode(), v.getKind().value(), v.getValue());
	}

	/** The discount this voucher gives on {@code base} centavos of rental. */
	@Transactional(readOnly = true)
	public long discountOn(UUID voucherId, long base) {
		return vouchers.findById(voucherId).map(v -> v.discountOn(base)).orElse(0L);
	}

	/**
	 * Holds one use for a new booking. Checks the code again under its lock: it must still be open, with a use left
	 * overall and for this guest (409 {@code voucher_used_up}, {@code voucher_limit_reached},
	 * {@code voucher_closed}).
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void redeem(UUID businessId, UUID voucherId, UUID customerId, UUID reservationId, long discount) {
		locks.lock("voucher", voucherId);
		Voucher v = load(businessId, voucherId);
		Instant now = clock.instant();
		if (!v.isActive() || !now.isBefore(v.getEndsAt())) {
			throw ApiException.conflict("voucher_closed",
					"The code " + v.getCode() + " no longer works. Check the price again without it.");
		}
		if (v.getMaxUses() != null && redemptions.countCounting(v.getId()) >= v.getMaxUses()) {
			throw ApiException.conflict("voucher_used_up",
					"The code " + v.getCode() + " has just been used up. Check the price again without it.");
		}
		List<UUID> group = customers.groupIds(businessId, customers.surviving(businessId, customerId));
		if (v.getPerGuest() != null && redemptions.countCountingFor(v.getId(), group) >= v.getPerGuest()) {
			throw ApiException.conflict("voucher_limit_reached",
					"You have already used the code " + v.getCode() + ". Check the price again without it.");
		}
		redemptions.save(new VoucherRedemption(businessId, v.getId(), customerId, reservationId, discount));
		redemptions.flush();
	}

	/** The booking was confirmed: its held use now counts for good. Safe to repeat. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void markUsed(UUID reservationId) {
		Instant now = clock.instant();
		redemptions.findByReservationId(reservationId).forEach(r -> r.use(now));
	}

	/** The hold expired or the booking was canceled before confirmation: the use goes back. Safe to repeat. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void release(UUID reservationId) {
		Instant now = clock.instant();
		redemptions.findByReservationId(reservationId).forEach(r -> r.release(now));
	}

	private Voucher load(UUID businessId, UUID voucherId) {
		return vouchers.findByIdAndBusinessId(voucherId, businessId).orElseThrow(() -> ApiException.notFound("Voucher"));
	}

	private VoucherView view(Voucher v) {
		long counting = redemptions.countCounting(v.getId());
		Instant now = clock.instant();
		String status = !v.isActive() ? "off" : now.isBefore(v.getStartsAt()) ? "scheduled"
				: !now.isBefore(v.getEndsAt()) ? "ended"
						: v.getMaxUses() != null && counting >= v.getMaxUses() ? "used_up" : "open";
		return new VoucherView(v.getId(), v.getCode(), v.getDescription(), v.getKind().value(), v.getValue(),
				v.getStartsAt(), v.getEndsAt(), v.getMaxUses(), v.getPerGuest(), v.isActive(), counting, status,
				v.getCreatedAt());
	}

	private static void checkWindow(Instant starts, Instant ends) {
		if (ends == null) {
			throw ApiException.invalidField("endsAt", "Choose when the code stops working.");
		}
		if (!ends.isAfter(starts)) {
			throw ApiException.invalidField("endsAt", "The end must be after the start.");
		}
	}

	private static void checkLimits(Integer maxUses, Integer perGuest) {
		if (maxUses != null && maxUses < 1) {
			throw ApiException.invalidField("maxUses", "Allow at least one use, or leave it empty for no limit.");
		}
		if (perGuest != null && perGuest < 1) {
			throw ApiException.invalidField("perGuest", "Allow at least one use, or leave it empty for no limit.");
		}
	}

	static String normalizeCode(String code) {
		return code == null || code.isBlank() ? null : code.strip().toUpperCase(Locale.ROOT);
	}

	private static String clean(String value) {
		return value == null || value.isBlank() ? null : value.strip();
	}

	private static Map<String, Object> describe(Voucher v) {
		Map<String, Object> map = new LinkedHashMap<>();
		map.put("code", v.getCode());
		map.put("description", v.getDescription());
		map.put("kind", v.getKind().value());
		map.put("value", v.getValue());
		map.put("startsAt", v.getStartsAt().toString());
		map.put("endsAt", v.getEndsAt().toString());
		map.put("maxUses", v.getMaxUses());
		map.put("perGuest", v.getPerGuest());
		map.put("active", v.isActive());
		return map;
	}

	/** {@code value}: basis points for percent, centavos for amount. {@code startsAt} defaults to now. */
	public record VoucherInput(String code, String description, String kind, Long value, Instant startsAt,
			Instant endsAt, Integer maxUses, Integer perGuest) {
	}

	/** Empty limits remove the limit; an empty {@code endsAt} or {@code active} keeps the current value. */
	public record VoucherChange(String description, Instant endsAt, Integer maxUses, Integer perGuest, Boolean active) {
	}

	public record VoucherOffer(UUID voucherId, String code, String kind, long value) {
	}

	/**
	 * {@code uses}: held and counted uses. {@code status}: open, scheduled, ended, used_up or off.
	 */
	public record VoucherView(UUID id, String code, String description, String kind, long value, Instant startsAt,
			Instant endsAt, Integer maxUses, Integer perGuest, boolean active, long uses, String status,
			Instant createdAt) {
	}

	public record RedemptionView(UUID id, UUID reservationId, UUID customerId, String customerName, long discount,
			String state, Instant heldAt, Instant usedAt, Instant releasedAt) {
	}

	public record VoucherDetail(VoucherView voucher, List<RedemptionView> redemptions) {
	}

}
