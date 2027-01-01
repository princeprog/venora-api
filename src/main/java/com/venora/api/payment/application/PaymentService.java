package com.venora.api.payment.application;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import com.venora.api.access.application.AccessContext;
import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.booking.application.BookingLifecycle;
import com.venora.api.booking.application.BookingLifecycle.BookingRef;
import com.venora.api.booking.application.ReservationBalances.Balance;
import com.venora.api.business.application.BranchService;
import com.venora.api.business.application.BranchService.BranchView;
import com.venora.api.business.application.BusinessService;
import com.venora.api.customer.application.CustomerService;
import com.venora.api.customer.application.CustomerService.CustomerView;
import com.venora.api.payment.application.AdjustmentService.AdjustmentView;
import com.venora.api.payment.application.RefundService.RefundView;
import com.venora.api.payment.domain.AdjustmentRepository;
import com.venora.api.payment.domain.Payment;
import com.venora.api.payment.domain.PaymentAttempt;
import com.venora.api.payment.domain.PaymentAttemptRepository;
import com.venora.api.payment.domain.PaymentMethod;
import com.venora.api.payment.domain.PaymentProof;
import com.venora.api.payment.domain.PaymentProofRepository;
import com.venora.api.payment.domain.PaymentRepository;
import com.venora.api.payment.domain.Receipt;
import com.venora.api.payment.domain.ReceiptRepository;
import com.venora.api.payment.domain.RefundRepository;
import com.venora.api.platform.application.RequestKeys;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.persistence.AdvisoryLocks;
import com.venora.api.shared.storage.FileStorage;
import com.venora.api.shared.storage.UploadedFiles;
import com.venora.api.venue.application.SpaceService;

/**
 * Rental payments. Every payment starts as an attempt. Cash and transfers staff have already matched are approved at
 * the desk; guest proofs wait for review and add nothing until approved. An approval posts exactly one payment with a
 * receipt number, then the booking decides whether the deposit is covered.
 */
@Service
public class PaymentService {

	static final long MAX_PROOF_BYTES = 8L * 1024 * 1024;

	private final PaymentAttemptRepository attempts;

	private final PaymentProofRepository proofs;

	private final PaymentRepository payments;

	private final ReceiptRepository receipts;

	private final RefundRepository refunds;

	private final AdjustmentRepository adjustments;

	private final Balances balances;

	private final BookingLifecycle lifecycle;

	private final ShiftService shifts;

	private final RefundService refundService;

	private final BusinessAccess access;

	private final RequestKeys requestKeys;

	private final FileStorage storage;

	private final CustomerService customers;

	private final BusinessService businesses;

	private final BranchService branches;

	private final SpaceService spaces;

	private final AdvisoryLocks locks;

	private final ApplicationEventPublisher publisher;

	private final Clock clock;

	PaymentService(PaymentAttemptRepository attempts, PaymentProofRepository proofs, PaymentRepository payments,
			ReceiptRepository receipts, RefundRepository refunds, AdjustmentRepository adjustments, Balances balances,
			BookingLifecycle lifecycle, ShiftService shifts, RefundService refundService, BusinessAccess access,
			RequestKeys requestKeys, FileStorage storage, CustomerService customers, BusinessService businesses,
			BranchService branches, SpaceService spaces, AdvisoryLocks locks, ApplicationEventPublisher publisher,
			Clock clock) {
		this.attempts = attempts;
		this.proofs = proofs;
		this.payments = payments;
		this.receipts = receipts;
		this.refunds = refunds;
		this.adjustments = adjustments;
		this.balances = balances;
		this.lifecycle = lifecycle;
		this.shifts = shifts;
		this.refundService = refundService;
		this.access = access;
		this.requestKeys = requestKeys;
		this.storage = storage;
		this.customers = customers;
		this.businesses = businesses;
		this.branches = branches;
		this.spaces = spaces;
		this.locks = locks;
		this.publisher = publisher;
		this.clock = clock;
	}

	/**
	 * Money taken at the desk: cash (needs the caller's open shift) or a transfer staff matched with the venue's own
	 * record. Approved at once. A repeated request key returns the first result without a second payment.
	 */
	@Transactional
	public PaymentResult recordAtDesk(UUID reservationId, DeskPayment in, String requestKey) {
		BookingRef ref = lifecycle.lock(reservationId);
		AccessContext ctx = access.require(ref.businessId(), Permissions.PAYMENTS_VERIFY, ref.branchId());
		var key = new RequestKeys.Key(ref.businessId(), ctx.userId(), "business:" + ref.businessId(), "desk-payment",
				requestKey);
		return requestKeys.once(key, new KeyedDesk(reservationId, in), PaymentResult.class, () -> {
			PaymentMethod method = method(in.method());
			requirePayable(ref);
			String reference = clean(in.reference());
			if (method != PaymentMethod.CASH && reference == null) {
				throw ApiException.invalidField("reference", "Enter the transfer reference you matched.");
			}
			requireAmount(ref, in.amount());
			requireNewReference(ref.businessId(), method, reference);
			UUID shiftId = shifts.openShiftId(ref.branchId(), ctx.memberId()).orElse(null);
			if (method == PaymentMethod.CASH && shiftId == null) {
				throw ApiException.conflict("no_open_shift", "Open your shift before taking cash.");
			}
			Instant now = clock.instant();
			PaymentAttempt attempt = attempts.save(new PaymentAttempt(ref.businessId(), ref.branchId(), ref.id(),
					ref.customerId(), method, reference, in.amount(), false, now));
			attempt.approve(ctx.memberId(), now);
			Payment payment = post(attempt, ref, shiftId, now);
			return result(attempt, payment, ref.id());
		});
	}

	/** A guest's transfer proof from the checkout page. Moves a live hold to review; a late one is flagged. */
	@Transactional
	public AttemptView submitGuestProof(String token, ProofInput in, MultipartFile file, String requestKey) {
		BookingRef ref = lifecycle.lockForLink(token);
		UploadedFiles.Checked checked = UploadedFiles.check(file, UploadedFiles.PROOFS, MAX_PROOF_BYTES, "file");
		var key = new RequestKeys.Key(ref.businessId(), null, "booking:" + ref.id(), "proof", requestKey);
		return requestKeys.once(key, new KeyedProof(in, sha256(checked.bytes())), AttemptView.class,
				() -> submit(ref, in, checked, false));
	}

	/** Staff attach a proof the guest sent another way; it waits for review like a guest's. */
	@Transactional
	public AttemptView submitStaffProof(UUID reservationId, ProofInput in, MultipartFile file, String requestKey) {
		BookingRef ref = lifecycle.lock(reservationId);
		AccessContext ctx = access.require(ref.businessId(), Permissions.BOOKINGS_MANAGE, ref.branchId());
		UploadedFiles.Checked checked = UploadedFiles.check(file, UploadedFiles.PROOFS, MAX_PROOF_BYTES, "file");
		var key = new RequestKeys.Key(ref.businessId(), ctx.userId(), "business:" + ref.businessId(), "staff-proof",
				requestKey);
		return requestKeys.once(key, new KeyedProof(in, sha256(checked.bytes())), AttemptView.class,
				() -> submit(ref, in, checked, true));
	}

	/**
	 * A player's transfer proof for their share of a booking (the play module checks the share and keeps the request
	 * key). It waits for review like the guest's own, and once approved is one payment of the booking.
	 */
	@Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
	public AttemptView submitShareProof(UUID reservationId, ProofInput in, MultipartFile file) {
		BookingRef ref = lifecycle.lock(reservationId);
		if (ref.ended()) {
			throw ApiException.conflict("invalid_state", "This booking is " + ref.state() + ".");
		}
		UploadedFiles.Checked checked = UploadedFiles.check(file, UploadedFiles.PROOFS, MAX_PROOF_BYTES, "file");
		return submit(ref, in, checked, false);
	}

	private AttemptView submit(BookingRef ref, ProofInput in, UploadedFiles.Checked checked, boolean byStaff) {
		PaymentMethod method = method(in.method());
		if (method == PaymentMethod.CASH) {
			throw ApiException.invalidField("method", "Cash is paid at the front desk.");
		}
		String reference = clean(in.reference());
		if (reference == null) {
			throw ApiException.invalidField("reference", "Enter the reference number from your transfer.");
		}
		if (in.amount() <= 0) {
			throw ApiException.invalidField("amount", "Enter the amount you sent.");
		}
		if (!ref.ended()) {
			requireAmount(ref, in.amount());
		}
		requireNewReference(ref.businessId(), method, reference);
		boolean inTime = lifecycle.proofSubmitted(ref.id(), byStaff,
				Map.of("amount", in.amount(), "method", method.value()));
		Instant now = clock.instant();
		PaymentAttempt attempt = attempts.save(new PaymentAttempt(ref.businessId(), ref.branchId(), ref.id(),
				ref.customerId(), method, reference, in.amount(), !inTime, now));
		String objectKey = "proofs/" + ref.businessId() + "/" + attempt.getId() + "." + checked.extension();
		storage.write(objectKey, checked.bytes());
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCompletion(int status) {
				if (status == STATUS_ROLLED_BACK) {
					storage.delete(objectKey);
				}
			}
		});
		PaymentProof proof = proofs.save(new PaymentProof(ref.businessId(), attempt.getId(), objectKey,
				checked.mimeType(), now));
		return attemptView(attempt, List.of(proof.getId()), lifecycle.lock(ref.id()), null);
	}

	/** Approve posts one payment; reject needs a reason and may open the guest's one correction window. */
	@Transactional
	public ReviewResult review(UUID attemptId, String decision, String reason) {
		PaymentAttempt attempt = attempts.lockById(attemptId).orElseThrow(() -> ApiException.notFound("Payment"));
		AccessContext ctx = access.require(attempt.getBusinessId(), Permissions.PAYMENTS_VERIFY, attempt.getBranchId());
		BookingRef ref = lifecycle.lock(attempt.getReservationId());
		Instant now = clock.instant();
		switch (decision == null ? "" : decision) {
			case "approve" -> {
				long due = balances.of(ref.id(), ref.total()).balance();
				attempt.approve(ctx.memberId(), now);
				Payment payment = post(attempt, ref, shifts.openShiftId(ref.branchId(), ctx.memberId()).orElse(null),
						now);
				if (!ref.ended() && attempt.getAmount() > Math.max(due, 0)) {
					refundService.owe(payment, attempt.getAmount() - Math.max(due, 0), "Paid more than was due");
				}
				publisher.publishEvent(new PaymentEvents.AttemptReviewed(attempt.getBusinessId(), attempt.getId(),
						ref.id(), payment.getId(), true));
				return new ReviewResult(attempt.getId(), attempt.getState().value(), payment.getId(),
						payment.getReceiptNo(), lifecycle.lock(ref.id()).state());
			}
			case "reject" -> {
				if (reason == null || reason.isBlank()) {
					throw ApiException.invalidField("reason", "Tell the guest why the proof was not accepted.");
				}
				attempt.reject(ctx.memberId(), now, reason.strip());
				lifecycle.proofRejected(ref.id(), attempts.existsByReservationIdAndStateAndIdNot(ref.id(),
						PaymentAttempt.State.SUBMITTED, attempt.getId()), reason.strip());
				publisher.publishEvent(new PaymentEvents.AttemptReviewed(attempt.getBusinessId(), attempt.getId(),
						ref.id(), null, false));
				return new ReviewResult(attempt.getId(), attempt.getState().value(), null, null,
						lifecycle.lock(ref.id()).state());
			}
			default -> throw ApiException.invalidField("decision", "Choose approve or reject.");
		}
	}

	/** Proofs waiting for a decision, oldest first. */
	@Transactional(readOnly = true)
	public List<AttemptView> queue(UUID businessId, UUID branchId) {
		AccessContext ctx = branchId == null ? access.require(businessId, Permissions.PAYMENTS_VERIFY)
				: access.require(businessId, Permissions.PAYMENTS_VERIFY, branchId);
		Collection<UUID> visible = branchId != null ? Set.of(branchId)
				: branches.all(businessId).stream().map(BranchView::id).filter(ctx::canAccessBranch).toList();
		if (visible.isEmpty()) {
			return List.of();
		}
		List<PaymentAttempt> waiting = attempts.findQueue(businessId, visible, PaymentAttempt.State.SUBMITTED);
		return views(businessId, waiting);
	}

	/** Everything about the money on one booking, for staff. */
	@Transactional(readOnly = true)
	public BookingMoney money(UUID reservationId) {
		BookingRef ref = ref(reservationId);
		access.requireRead(ref.businessId(), Permissions.CALENDAR_VIEW, ref.branchId());
		Balance b = balances.of(ref.id(), ref.total());
		return new BookingMoney(ref.id(), ref.reference(), ref.total(), ref.deposit(), b.adjustments(), b.paid(),
				b.refunded(), b.balance(), views(ref.businessId(), attempts.findByReservationIdOrderBySubmittedAt(ref.id())),
				payments.findByReservationIdOrderByReceivedAt(ref.id()).stream().map(PaymentService::paymentView).toList(),
				refunds.findByReservationIdOrderByCreatedAt(ref.id()).stream().map(RefundService::view).toList(),
				adjustments.findByReservationIdOrderByPostedAt(ref.id()).stream().map(AdjustmentService::view).toList());
	}

	/** The guest's own payments and proofs, through the private link. */
	@Transactional(readOnly = true)
	public GuestMoney guestMoney(String token) {
		BookingRef ref = lifecycle.forLink(token);
		Balance b = balances.of(ref.id(), ref.total());
		List<GuestAttempt> sent = attempts.findByReservationIdOrderBySubmittedAt(ref.id())
			.stream()
			.filter(a -> a.getMethod() != PaymentMethod.CASH)
			.map(a -> new GuestAttempt(a.getMethod().value(), a.getAmount(), a.getState().value(), a.isLate(),
					a.getSubmittedAt(), a.getState() == PaymentAttempt.State.REJECTED ? a.getReason() : null))
			.toList();
		return new GuestMoney(ref.reference(), ref.total(), b.adjustments(), b.paid(), b.refunded(), b.balance(),
				payments.findByReservationIdOrderByReceivedAt(ref.id()).stream().map(PaymentService::paymentView).toList(),
				sent);
	}

	@Transactional(readOnly = true)
	public ProofContent proof(UUID proofId) {
		PaymentProof proof = proofs.findById(proofId).orElseThrow(() -> ApiException.notFound("Proof"));
		PaymentAttempt attempt = attempts.findById(proof.getAttemptId()).orElseThrow();
		access.require(attempt.getBusinessId(), Permissions.PAYMENTS_VERIFY, attempt.getBranchId());
		return new ProofContent(storage.read(proof.getObjectKey()), proof.getMimeType());
	}

	@Transactional(readOnly = true)
	public ReceiptView receipt(UUID paymentId) {
		Payment payment = payments.findById(paymentId).orElseThrow(() -> ApiException.notFound("Payment"));
		access.requireRead(payment.getBusinessId(), Permissions.CALENDAR_VIEW, payment.getBranchId());
		Receipt receipt = receipts.findByPaymentId(paymentId).orElseThrow();
		return new ReceiptView(payment.getReceiptNo(), receipt.getIssuedAt(), receipt.getSnapshot());
	}

	/** Posts the payment with the next receipt number and tells the booking. */
	private Payment post(PaymentAttempt attempt, BookingRef ref, UUID shiftId, Instant now) {
		locks.lock("receipt", ref.businessId());
		long seq = payments.maxReceiptSeq(ref.businessId()) + 1;
		Payment payment = payments.saveAndFlush(new Payment(attempt, shiftId, now, seq));
		receipts.save(new Receipt(ref.businessId(), payment.getId(), snapshot(payment, attempt, ref), now));
		Map<String, Object> info = new LinkedHashMap<>();
		info.put("paymentId", payment.getId().toString());
		info.put("amount", payment.getAmount());
		info.put("method", payment.getMethod().value());
		info.put("receiptNo", payment.getReceiptNo());
		lifecycle.fundsVerified(ref.id(), info);
		if (ref.ended()) {
			refundService.owe(payment, payment.getAmount(),
					"Paid after the booking was " + ref.state() + "; return the money or arrange another time");
		}
		return payment;
	}

	private Map<String, Object> snapshot(Payment p, PaymentAttempt a, BookingRef ref) {
		BranchView branch = branches.get(ref.businessId(), ref.branchId());
		CustomerView guest = customers.get(ref.businessId(), ref.customerId());
		Balance b = balances.of(ref.id(), ref.total());
		Map<String, Object> s = new LinkedHashMap<>();
		s.put("receiptNo", p.getReceiptNo());
		s.put("businessName", businesses.get(ref.businessId()).name());
		s.put("branchName", branch.name());
		s.put("branchAddress", branch.address());
		s.put("timeZone", branch.timeZone());
		s.put("reference", ref.reference());
		s.put("guestName", guest.name());
		s.put("spaceName", spaces.find(ref.spaceId()).name());
		s.put("startsAt", ref.startsAt().toString());
		s.put("endsAt", ref.endsAt().toString());
		s.put("method", p.getMethod().value());
		s.put("transferReference", a.getReference());
		s.put("amount", p.getAmount());
		s.put("currency", p.getCurrency());
		s.put("receivedAt", p.getReceivedAt().toString());
		s.put("charges", ref.total() + b.adjustments());
		s.put("paidToDate", b.paid());
		s.put("balanceAfter", b.balance());
		return s;
	}

	private List<AttemptView> views(UUID businessId, List<PaymentAttempt> list) {
		if (list.isEmpty()) {
			return List.of();
		}
		Map<UUID, List<UUID>> proofIds = proofs.findByAttemptIdIn(list.stream().map(PaymentAttempt::getId).toList())
			.stream()
			.collect(Collectors.groupingBy(PaymentProof::getAttemptId,
					Collectors.mapping(PaymentProof::getId, Collectors.toList())));
		Map<UUID, BookingRef> refs = lifecycle.refs(list.stream().map(PaymentAttempt::getReservationId).toList());
		Map<UUID, CustomerView> people = customers.byIds(businessId,
				refs.values().stream().map(BookingRef::customerId).collect(Collectors.toSet()));
		return list.stream().map(a -> {
			BookingRef ref = refs.get(a.getReservationId());
			CustomerView guest = people.get(ref.customerId());
			return attemptView(a, proofIds.getOrDefault(a.getId(), List.of()), ref, guest == null ? null : guest.name());
		}).toList();
	}

	private static AttemptView attemptView(PaymentAttempt a, List<UUID> proofIds, BookingRef ref, String guestName) {
		return new AttemptView(a.getId(), a.getReservationId(), ref.reference(), ref.state(), guestName,
				ref.startsAt(), a.getMethod().value(), a.getReference(), a.getAmount(), a.getState().value(), a.isLate(),
				a.getSubmittedAt(), a.getReviewedAt(), a.getReason(), proofIds);
	}

	private static PaymentView paymentView(Payment p) {
		return new PaymentView(p.getId(), p.getReceiptNo(), p.getMethod().value(), p.getAmount(), p.getReceivedAt());
	}

	private PaymentResult result(PaymentAttempt attempt, Payment payment, UUID reservationId) {
		BookingRef after = lifecycle.lock(reservationId);
		Balance b = balances.of(after.id(), after.total());
		return new PaymentResult(attempt.getId(), payment.getId(), payment.getReceiptNo(), payment.getMethod().value(),
				payment.getAmount(), after.state(), b.paid(), b.balance());
	}

	private BookingRef ref(UUID reservationId) {
		BookingRef ref = lifecycle.refs(List.of(reservationId)).get(reservationId);
		if (ref == null) {
			throw ApiException.notFound("Booking");
		}
		return ref;
	}

	private void requireAmount(BookingRef ref, long amount) {
		if (amount <= 0) {
			throw ApiException.invalidField("amount", "Enter the amount received.");
		}
		long due = balances.of(ref.id(), ref.total()).balance();
		if (amount > due) {
			throw new ApiException(HttpStatus.CONFLICT, "amount_exceeds_balance",
					"That is more than the amount due on this booking.", Map.of("due", Math.max(due, 0)));
		}
	}

	private void requireNewReference(UUID businessId, PaymentMethod method, String reference) {
		if (reference != null && attempts.referenceUsed(businessId, method, reference)) {
			throw ApiException.conflict("duplicate_reference",
					"This reference was already recorded. Check the transfer before recording it again.");
		}
	}

	private static void requirePayable(BookingRef ref) {
		if (Set.of("expired", "canceled", "no_show").contains(ref.state())) {
			throw ApiException.conflict("invalid_state", "This booking is " + ref.state().replace('_', '-') + ".");
		}
	}

	private static PaymentMethod method(String text) {
		PaymentMethod method = PaymentMethod.of(text);
		if (method == null) {
			throw ApiException.invalidField("method", "Choose cash, gcash, maya or bank_transfer.");
		}
		return method;
	}

	private static String clean(String text) {
		return text == null || text.isBlank() ? null : text.strip();
	}

	private static String sha256(byte[] bytes) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	public record DeskPayment(String method, long amount, String reference) {
	}

	public record ProofInput(String method, long amount, String reference) {
	}

	record KeyedDesk(UUID reservationId, DeskPayment input) {
	}

	record KeyedProof(ProofInput input, String fileDigest) {
	}

	/** {@code paid} is verified money; {@code balance} what is still due after this payment. */
	public record PaymentResult(UUID attemptId, UUID paymentId, String receiptNo, String method, long amount,
			String bookingState, long paid, long balance) {
	}

	public record AttemptView(UUID id, UUID reservationId, String bookingReference, String bookingState,
			String guestName, Instant startsAt, String method, String reference, long amount, String state,
			boolean late, Instant submittedAt, Instant reviewedAt, String reason, List<UUID> proofIds) {
	}

	public record ReviewResult(UUID attemptId, String state, UUID paymentId, String receiptNo, String bookingState) {
	}

	public record PaymentView(UUID id, String receiptNo, String method, long amount, Instant receivedAt) {
	}

	public record BookingMoney(UUID reservationId, String reference, long total, long deposit, long adjustments,
			long paid, long refunded, long balance, List<AttemptView> attempts, List<PaymentView> payments,
			List<RefundView> refunds, List<AdjustmentView> adjustmentLines) {
	}

	public record GuestAttempt(String method, long amount, String state, boolean late, Instant submittedAt,
			String reason) {
	}

	public record GuestMoney(String reference, long total, long adjustments, long paid, long refunded, long balance,
			List<PaymentView> payments, List<GuestAttempt> proofs) {
	}

	public record ProofContent(byte[] bytes, String mimeType) {
	}

	public record ReceiptView(String receiptNo, Instant issuedAt, Map<String, Object> details) {
	}

}
