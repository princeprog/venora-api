package com.venora.api.payment.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.application.AccessContext;
import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.business.application.BranchService;
import com.venora.api.business.application.BranchService.BranchView;
import com.venora.api.payment.domain.Payment;
import com.venora.api.payment.domain.PaymentMethod;
import com.venora.api.payment.domain.PaymentRepository;
import com.venora.api.payment.domain.Refund;
import com.venora.api.payment.domain.RefundRepository;
import com.venora.api.payment.domain.RegisterShift;
import com.venora.api.payment.domain.RegisterShiftRepository;
import com.venora.api.payment.domain.ShiftTotal;
import com.venora.api.payment.domain.ShiftTotalRepository;
import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.platform.application.Outbox;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.persistence.AdvisoryLocks;

/**
 * Register shifts. Cash needs an open shift; payments and refunds recorded during a shift count toward its expected
 * totals. Closing compares expected with counted per method, and any difference needs a note and alerts managers.
 */
@Service
public class ShiftService {

	private static final Duration MAX_RANGE = Duration.ofDays(62);

	private final RegisterShiftRepository shifts;

	private final ShiftTotalRepository totals;

	private final PaymentRepository payments;

	private final RefundRepository refunds;

	private final BranchService branches;

	private final BusinessAccess access;

	private final AdvisoryLocks locks;

	private final ActivityRecorder activity;

	private final Outbox outbox;

	private final Clock clock;

	ShiftService(RegisterShiftRepository shifts, ShiftTotalRepository totals, PaymentRepository payments,
			RefundRepository refunds, BranchService branches, BusinessAccess access, AdvisoryLocks locks,
			ActivityRecorder activity, Outbox outbox, Clock clock) {
		this.shifts = shifts;
		this.totals = totals;
		this.payments = payments;
		this.refunds = refunds;
		this.branches = branches;
		this.access = access;
		this.locks = locks;
		this.activity = activity;
		this.outbox = outbox;
		this.clock = clock;
	}

	@Transactional
	public ShiftView open(UUID businessId, UUID branchId, long openingCash) {
		AccessContext ctx = access.require(businessId, Permissions.PAYMENTS_VERIFY, branchId);
		if (openingCash < 0) {
			throw ApiException.invalidField("openingCash", "Enter the cash in the drawer, zero or more.");
		}
		locks.lock("shift", ctx.memberId());
		if (shifts.findOpen(branchId, ctx.memberId()).isPresent()) {
			throw ApiException.conflict("shift_already_open", "You already have an open shift at this branch.");
		}
		RegisterShift shift = shifts.save(new RegisterShift(businessId, branchId, ctx.memberId(), openingCash,
				clock.instant()));
		activity.record(businessId, "shift.opened", "register_shift", shift.getId(), null,
				Map.of("openingCash", openingCash), null);
		return view(shift, expected(shift), List.of());
	}

	/** The caller's open shift at the branch with its running totals, if any. */
	@Transactional(readOnly = true)
	public Optional<ShiftView> current(UUID businessId, UUID branchId) {
		AccessContext ctx = access.require(businessId, Permissions.PAYMENTS_VERIFY, branchId);
		return shifts.findOpen(branchId, ctx.memberId()).map(s -> view(s, expected(s), List.of()));
	}

	/** Closes with counted amounts. Cash must be counted; other methods default to what was recorded. */
	@Transactional
	public ShiftView close(UUID shiftId, List<Count> counts) {
		RegisterShift shift = shifts.lockById(shiftId).orElseThrow(() -> ApiException.notFound("Shift"));
		AccessContext ctx = access.require(shift.getBusinessId(), Permissions.PAYMENTS_VERIFY, shift.getBranchId());
		if (!shift.getOpenedBy().equals(ctx.memberId())) {
			ctx.require(Permissions.BOOKINGS_OVERRIDE_POLICY);
		}
		if (!shift.isOpen()) {
			throw ApiException.conflict("shift_closed", "This shift is already closed.");
		}
		Map<PaymentMethod, Count> given = new EnumMap<>(PaymentMethod.class);
		for (Count c : counts == null ? List.<Count>of() : counts) {
			PaymentMethod method = PaymentMethod.of(c.method());
			if (method == null) {
				throw ApiException.invalidField("counts", "Use cash, gcash, maya or bank_transfer.");
			}
			given.put(method, c);
		}
		if (!given.containsKey(PaymentMethod.CASH)) {
			throw ApiException.invalidField("counts", "Count the cash in the drawer.");
		}
		Map<PaymentMethod, Long> expected = expected(shift);
		List<ShiftTotal> saved = new ArrayList<>();
		List<Map<String, Object>> differences = new ArrayList<>();
		for (PaymentMethod method : PaymentMethod.values()) {
			long exp = expected.getOrDefault(method, 0L);
			Count c = given.get(method);
			long counted = c == null ? exp : c.counted();
			String notes = c == null || c.notes() == null || c.notes().isBlank() ? null : c.notes().strip();
			if (counted < 0) {
				throw ApiException.invalidField("counts", "Counted amounts cannot be negative.");
			}
			if (counted != exp && notes == null) {
				throw ApiException.invalidField("counts",
						"Explain the " + method.value().replace('_', ' ') + " difference before closing.");
			}
			saved.add(totals.save(new ShiftTotal(shift.getBusinessId(), shift.getId(), method, exp, counted, notes)));
			if (counted != exp) {
				Map<String, Object> d = new LinkedHashMap<>();
				d.put("method", method.value());
				d.put("expected", exp);
				d.put("counted", counted);
				d.put("notes", notes);
				differences.add(d);
			}
		}
		shift.close(ctx.memberId(), clock.instant());
		activity.record(shift.getBusinessId(), "shift.closed", "register_shift", shift.getId(), null,
				Map.of("differences", differences.size()), null);
		if (!differences.isEmpty()) {
			BranchView branch = branches.get(shift.getBusinessId(), shift.getBranchId());
			Map<String, Object> payload = new LinkedHashMap<>();
			payload.put("shiftId", shift.getId().toString());
			payload.put("branchId", shift.getBranchId().toString());
			payload.put("branchName", branch.name());
			payload.put("timeZone", branch.timeZone());
			payload.put("closedAt", shift.getClosedAt().toString());
			payload.put("differences", differences);
			outbox.add(shift.getBusinessId(), "shift.difference", payload);
		}
		return view(shift, expected, saved);
	}

	/** A manager marks a closed shift's totals as reviewed. */
	@Transactional
	public ShiftView review(UUID shiftId) {
		RegisterShift shift = shifts.findById(shiftId).orElseThrow(() -> ApiException.notFound("Shift"));
		AccessContext ctx = access.require(shift.getBusinessId(), Permissions.REPORTS_VIEW, shift.getBranchId());
		if (shift.isOpen()) {
			throw ApiException.conflict("shift_open", "Close the shift before reviewing it.");
		}
		List<ShiftTotal> saved = totals.findByShiftId(shift.getId());
		saved.forEach(t -> t.review(ctx.memberId(), clock.instant()));
		activity.record(shift.getBusinessId(), "shift.reviewed", "register_shift", shift.getId(), null, null, null);
		return view(shift, expected(shift), saved);
	}

	@Transactional(readOnly = true)
	public List<ShiftView> list(UUID businessId, UUID branchId, Instant from, Instant to) {
		if (!to.isAfter(from) || Duration.between(from, to).compareTo(MAX_RANGE) > 0) {
			throw ApiException.invalidField("to", "Choose a range of up to 62 days.");
		}
		access.requireRead(businessId, Permissions.REPORTS_VIEW, branchId);
		return shifts.findInRange(businessId, Set.of(branchId), from, to)
			.stream()
			.map(s -> view(s, expected(s), totals.findByShiftId(s.getId())))
			.toList();
	}

	/** The member's open shift at the branch, for tagging payments and refunds. */
	Optional<UUID> openShiftId(UUID branchId, UUID memberId) {
		return memberId == null ? Optional.empty() : shifts.findOpen(branchId, memberId).map(RegisterShift::getId);
	}

	/** Opening cash plus payments, minus completed refunds, per method. */
	private Map<PaymentMethod, Long> expected(RegisterShift shift) {
		Map<PaymentMethod, Long> sums = new EnumMap<>(PaymentMethod.class);
		sums.put(PaymentMethod.CASH, shift.getOpeningCash());
		List<Payment> taken = payments.findByShiftId(shift.getId());
		taken.forEach(p -> sums.merge(p.getMethod(), p.getAmount(), Long::sum));
		List<Refund> returned = refunds.findByShiftIdAndState(shift.getId(), Refund.State.COMPLETED);
		if (!returned.isEmpty()) {
			Map<UUID, PaymentMethod> methods = new HashMap<>();
			payments.findAllById(returned.stream().map(Refund::getPaymentId).collect(Collectors.toSet()))
				.forEach(p -> methods.put(p.getId(), p.getMethod()));
			returned.forEach(r -> sums.merge(methods.get(r.getPaymentId()), -r.getAmount(), Long::sum));
		}
		return sums;
	}

	private static ShiftView view(RegisterShift s, Map<PaymentMethod, Long> expected, List<ShiftTotal> saved) {
		List<TotalView> rows = new ArrayList<>();
		if (saved.isEmpty()) {
			for (PaymentMethod m : PaymentMethod.values()) {
				rows.add(new TotalView(m.value(), expected.getOrDefault(m, 0L), null, null, null));
			}
		}
		else {
			saved.forEach(t -> rows.add(new TotalView(t.getMethod().value(), t.getExpected(), t.getCounted(),
					t.getNotes(), t.getReviewedAt())));
		}
		return new ShiftView(s.getId(), s.getBranchId(), s.getOpenedBy(), s.getClosedBy(), s.getOpenedAt(),
				s.getClosedAt(), s.getOpeningCash(), s.getStatus(), rows);
	}

	public record Count(String method, long counted, String notes) {
	}

	/** {@code counted} and {@code notes} are empty until the shift closes. */
	public record TotalView(String method, long expected, Long counted, String notes, Instant reviewedAt) {
	}

	public record ShiftView(UUID id, UUID branchId, UUID openedBy, UUID closedBy, Instant openedAt, Instant closedAt,
			long openingCash, String status, List<TotalView> totals) {
	}

}
