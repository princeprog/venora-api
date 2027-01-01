package com.venora.api.payment.application;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.application.AccessContext;
import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.booking.application.BookingEvents;
import com.venora.api.booking.application.BookingLifecycle;
import com.venora.api.booking.application.BookingLifecycle.BookingRef;
import com.venora.api.business.application.BranchService;
import com.venora.api.payment.domain.Payment;
import com.venora.api.payment.domain.PaymentAttemptRepository;
import com.venora.api.payment.domain.PaymentMethod;
import com.venora.api.payment.domain.PaymentRepository;
import com.venora.api.payment.domain.Refund;
import com.venora.api.payment.domain.RefundRepository;
import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.platform.application.RequestKeys;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.security.CurrentUser;

/**
 * Refunds against one original payment. Completed plus pending and approved refunds never exceed that payment. A
 * manager or owner approves; staff then record the transfer. Cancellations and expiries open refunds automatically
 * for the verified money owed back.
 */
@Service
public class RefundService {

	private final RefundRepository refunds;

	private final PaymentRepository payments;

	private final PaymentAttemptRepository attempts;

	private final BookingLifecycle lifecycle;

	private final ShiftService shifts;

	private final BranchService branches;

	private final BusinessAccess access;

	private final RequestKeys requestKeys;

	private final ActivityRecorder activity;

	private final ApplicationEventPublisher publisher;

	private final Clock clock;

	RefundService(RefundRepository refunds, PaymentRepository payments, PaymentAttemptRepository attempts,
			BookingLifecycle lifecycle, ShiftService shifts, BranchService branches, BusinessAccess access,
			RequestKeys requestKeys, ActivityRecorder activity, ApplicationEventPublisher publisher, Clock clock) {
		this.refunds = refunds;
		this.payments = payments;
		this.attempts = attempts;
		this.lifecycle = lifecycle;
		this.shifts = shifts;
		this.branches = branches;
		this.access = access;
		this.requestKeys = requestKeys;
		this.activity = activity;
		this.publisher = publisher;
		this.clock = clock;
	}

	/** Staff ask to return part or all of one payment. Idempotent by request key. */
	@Transactional
	public RefundView request(UUID reservationId, RefundInput in, String requestKey) {
		BookingRef ref = lifecycle.lock(reservationId);
		AccessContext ctx = access.require(ref.businessId(), Permissions.BOOKINGS_MANAGE, ref.branchId());
		var key = new RequestKeys.Key(ref.businessId(), ctx.userId(), "business:" + ref.businessId(), "refund",
				requestKey);
		return requestKeys.once(key, new KeyedRefund(reservationId, in), RefundView.class, () -> {
			if (in.reason() == null || in.reason().isBlank()) {
				throw ApiException.invalidField("reason", "Give a reason for the refund.");
			}
			Payment payment = payments.lockById(in.paymentId())
				.filter(p -> p.getReservationId().equals(reservationId))
				.orElseThrow(() -> ApiException.invalidField("paymentId", "Choose a payment on this booking."));
			long refundable = refundable(payment);
			if (in.amount() <= 0 || in.amount() > refundable) {
				throw new ApiException(org.springframework.http.HttpStatus.CONFLICT, "refund_exceeds_payment",
						"You can refund up to the amount not yet refunded from this payment.",
						Map.of("refundable", refundable));
			}
			String recipient = in.recipientRef() == null || in.recipientRef().isBlank() ? recipient(payment)
					: in.recipientRef().strip();
			Refund refund = refunds.save(new Refund(payment, ctx.userId(), in.amount(), recipient, in.reason().strip(),
					clock.instant()));
			activity.record(ref.businessId(), "refund.requested", "refund", refund.getId(), null,
					Map.of("amount", in.amount(), "paymentId", payment.getId().toString()), in.reason().strip());
			lifecycle.balanceChanged(reservationId, "refund.requested", Map.of("amount", in.amount()));
			return view(refund);
		});
	}

	@Transactional
	public RefundView approve(UUID refundId, String note) {
		Refund refund = lock(refundId);
		AccessContext ctx = access.require(refund.getBusinessId(), Permissions.REFUNDS_APPROVE, refund.getBranchId());
		refund.approve(ctx.memberId(), clock.instant(), blankToNull(note));
		activity.record(refund.getBusinessId(), "refund.approved", "refund", refund.getId(), Map.of("state", "pending"),
				Map.of("state", "approved"), blankToNull(note));
		return view(refund);
	}

	@Transactional
	public RefundView reject(UUID refundId, String note) {
		Refund refund = lock(refundId);
		AccessContext ctx = access.require(refund.getBusinessId(), Permissions.REFUNDS_APPROVE, refund.getBranchId());
		if (note == null || note.isBlank()) {
			throw ApiException.invalidField("note", "Give a reason for rejecting the refund.");
		}
		refund.reject(ctx.memberId(), clock.instant(), note.strip());
		activity.record(refund.getBusinessId(), "refund.rejected", "refund", refund.getId(), Map.of("state", "pending"),
				Map.of("state", "rejected"), note.strip());
		settled(refund, "rejected", note.strip());
		return view(refund);
	}

	/** Records the money as sent. Cash comes out of the caller's open shift. Idempotent by request key. */
	@Transactional
	public RefundView complete(UUID refundId, String reference, String requestKey) {
		Refund refund = lock(refundId);
		AccessContext ctx = access.require(refund.getBusinessId(), Permissions.PAYMENTS_VERIFY, refund.getBranchId());
		var key = new RequestKeys.Key(refund.getBusinessId(), ctx.userId(), "business:" + refund.getBusinessId(),
				"refund-complete", requestKey);
		return requestKeys.once(key, Map.of("refundId", refundId.toString(), "reference", String.valueOf(reference)),
				RefundView.class, () -> {
					Payment payment = payments.findById(refund.getPaymentId()).orElseThrow();
					UUID shiftId = shifts.openShiftId(refund.getBranchId(), ctx.memberId()).orElse(null);
					String text = blankToNull(reference);
					if (payment.getMethod() == PaymentMethod.CASH && shiftId == null) {
						throw ApiException.conflict("no_open_shift", "Open your shift before paying out cash.");
					}
					if (payment.getMethod() != PaymentMethod.CASH && text == null) {
						throw ApiException.invalidField("reference", "Enter the transfer reference of the refund.");
					}
					refund.complete(text, shiftId, clock.instant());
					activity.record(refund.getBusinessId(), "refund.completed", "refund", refund.getId(),
							Map.of("state", "approved"), Map.of("state", "completed"), text);
					lifecycle.balanceChanged(refund.getReservationId(), "refund.completed",
							Map.of("amount", refund.getAmount(), "refundReference", text == null ? "" : text));
					settled(refund, "completed", text);
					return view(refund);
				});
	}

	/** The transfer did not go through. The money stays owed; request a new refund to try again. */
	@Transactional
	public RefundView fail(UUID refundId, String note) {
		Refund refund = lock(refundId);
		access.require(refund.getBusinessId(), Permissions.PAYMENTS_VERIFY, refund.getBranchId());
		if (note == null || note.isBlank()) {
			throw ApiException.invalidField("note", "Say what went wrong.");
		}
		refund.fail(note.strip(), clock.instant());
		activity.record(refund.getBusinessId(), "refund.failed", "refund", refund.getId(), Map.of("state", "approved"),
				Map.of("state", "failed"), note.strip());
		settled(refund, "failed", note.strip());
		return view(refund);
	}

	/** Open refund work for the caller's branches: pending, approved and failed. */
	@Transactional(readOnly = true)
	public List<RefundView> list(UUID businessId, UUID branchId, String state) {
		AccessContext ctx = branchId == null ? access.require(businessId, Permissions.BOOKINGS_MANAGE)
				: access.require(businessId, Permissions.BOOKINGS_MANAGE, branchId);
		Collection<UUID> visible = branchId != null ? Set.of(branchId)
				: branches.all(businessId).stream().map(b -> b.id()).filter(ctx::canAccessBranch).toList();
		if (visible.isEmpty()) {
			return List.of();
		}
		Set<Refund.State> states = state == null ? Set.of(Refund.State.PENDING, Refund.State.APPROVED, Refund.State.FAILED)
				: Set.of(parse(state));
		return refunds.findByStates(businessId, visible, states).stream().map(RefundService::view).toList();
	}

	/** Refunds of these payments, oldest first, without an access check: for modules matching their own records. */
	@Transactional(readOnly = true)
	public List<RefundView> byPayments(Collection<UUID> paymentIds) {
		return paymentIds.isEmpty() ? List.of()
				: refunds.findByPaymentIdInOrderByCreatedAt(paymentIds).stream().map(RefundService::view).toList();
	}

	private void settled(Refund refund, String outcome, String note) {
		publisher.publishEvent(new PaymentEvents.RefundSettled(refund.getBusinessId(), refund.getId(),
				refund.getPaymentId(), outcome, note));
	}

	@EventListener
	void onCanceled(BookingEvents.Canceled e) {
		distribute(e.reservationId(), e.refundDue(), e.actorId(), "Canceled: " + e.reason());
	}

	@EventListener
	void onExpired(BookingEvents.Expired e) {
		distribute(e.reservationId(), payments.sumByReservation(e.reservationId()), null,
				"The booking expired before it was confirmed");
	}

	/** Opens a refund owed for money that arrived after the booking ended or exceeded what was due. */
	@Transactional(propagation = Propagation.MANDATORY)
	void owe(Payment payment, long amount, String reason) {
		long take = Math.min(amount, refundable(payment));
		if (take > 0) {
			refunds.save(new Refund(payment, CurrentUser.findId().orElse(null), take, recipient(payment), reason,
					clock.instant()));
		}
	}

	/** Brings the booking's open and completed refunds up to {@code target}, newest payment first. */
	private void distribute(UUID reservationId, long target, UUID actorId, String reason) {
		long remaining = target - refunds.sumByReservationAndStates(reservationId, Refund.State.ACTIVE);
		List<Payment> paid = new ArrayList<>(payments.findByReservationIdOrderByReceivedAt(reservationId));
		java.util.Collections.reverse(paid);
		for (Payment p : paid) {
			if (remaining <= 0) {
				break;
			}
			long take = Math.min(remaining, refundable(p));
			if (take > 0) {
				refunds.save(new Refund(p, actorId, take, recipient(p), reason, clock.instant()));
				remaining -= take;
			}
		}
	}

	private long refundable(Payment p) {
		return p.getAmount() - refunds.sumByPaymentAndStates(p.getId(), Refund.State.ACTIVE);
	}

	private String recipient(Payment p) {
		String reference = attempts.findById(p.getAttemptId()).map(a -> a.getReference()).orElse(null);
		return "Original payer, " + p.getMethod().value().replace('_', ' ')
				+ (reference == null ? "" : " " + reference) + " (" + p.getReceiptNo() + ")";
	}

	private Refund lock(UUID refundId) {
		return refunds.lockById(refundId).orElseThrow(() -> ApiException.notFound("Refund"));
	}

	private static Refund.State parse(String state) {
		for (Refund.State s : Refund.State.values()) {
			if (s.value().equals(state)) {
				return s;
			}
		}
		throw ApiException.invalidField("state", "Use pending, approved, completed, failed or rejected.");
	}

	private static String blankToNull(String text) {
		return text == null || text.isBlank() ? null : text.strip();
	}

	static RefundView view(Refund r) {
		return new RefundView(r.getId(), r.getReservationId(), r.getPaymentId(), r.getBranchId(), r.getAmount(),
				r.getRecipientRef(), r.getReason(), r.getState().value(), r.getReference(), r.getDecisionNote(),
				r.getRequestedAt(), r.getApprovedAt(), r.getProcessedAt());
	}

	public record RefundInput(UUID paymentId, long amount, String recipientRef, String reason) {
	}

	record KeyedRefund(UUID reservationId, RefundInput input) {
	}

	public record RefundView(UUID id, UUID reservationId, UUID paymentId, UUID branchId, long amount,
			String recipientRef, String reason, String state, String reference, String decisionNote,
			Instant requestedAt, Instant decidedAt, Instant processedAt) {
	}

}
