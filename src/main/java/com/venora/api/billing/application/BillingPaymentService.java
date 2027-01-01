package com.venora.api.billing.application;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import com.venora.api.access.application.AccessContext;
import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.billing.application.InvoiceService.InvoiceView;
import com.venora.api.billing.application.InvoiceService.PaymentView;
import com.venora.api.billing.domain.BillingProof;
import com.venora.api.billing.domain.BillingProofRepository;
import com.venora.api.billing.domain.Subscription;
import com.venora.api.billing.domain.SubscriptionEvent;
import com.venora.api.billing.domain.SubscriptionEventRepository;
import com.venora.api.billing.domain.SubscriptionInvoice;
import com.venora.api.billing.domain.SubscriptionInvoiceRepository;
import com.venora.api.billing.domain.SubscriptionPayment;
import com.venora.api.billing.domain.SubscriptionPaymentRepository;
import com.venora.api.billing.domain.SubscriptionRepository;
import com.venora.api.business.application.BusinessService;
import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.platform.application.Outbox;
import com.venora.api.platform.application.RequestKeys;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.persistence.AdvisoryLocks;
import com.venora.api.shared.security.CurrentUser;
import com.venora.api.shared.security.VenoraPrincipal;
import com.venora.api.shared.storage.FileStorage;
import com.venora.api.shared.storage.UploadedFiles;

/**
 * Manual subscription payments: the owner submits a transfer reference (and optionally a screenshot), the platform
 * team verifies it. Only verified money pays an invoice; a submitted reference adds nothing.
 */
@Service
public class BillingPaymentService {

	private static final Set<String> METHODS = Set.of("gcash", "maya", "bank_transfer");

	private static final long MAX_PROOF_BYTES = 8L * 1024 * 1024;

	private static final UUID RECEIPT_LOCK = new UUID(0, 2);

	private final SubscriptionRepository subscriptions;

	private final SubscriptionEventRepository history;

	private final SubscriptionInvoiceRepository invoices;

	private final SubscriptionPaymentRepository payments;

	private final BillingProofRepository proofs;

	private final InvoiceService invoiceService;

	private final PlanService plans;

	private final BusinessAccess access;

	private final BusinessService businesses;

	private final RequestKeys requestKeys;

	private final AdvisoryLocks locks;

	private final ActivityRecorder activity;

	private final Outbox outbox;

	private final FileStorage storage;

	private final Clock clock;

	BillingPaymentService(SubscriptionRepository subscriptions, SubscriptionEventRepository history,
			SubscriptionInvoiceRepository invoices, SubscriptionPaymentRepository payments,
			BillingProofRepository proofs, InvoiceService invoiceService, PlanService plans, BusinessAccess access,
			BusinessService businesses, RequestKeys requestKeys, AdvisoryLocks locks, ActivityRecorder activity,
			Outbox outbox, FileStorage storage, Clock clock) {
		this.subscriptions = subscriptions;
		this.history = history;
		this.invoices = invoices;
		this.payments = payments;
		this.proofs = proofs;
		this.invoiceService = invoiceService;
		this.plans = plans;
		this.access = access;
		this.businesses = businesses;
		this.requestKeys = requestKeys;
		this.locks = locks;
		this.activity = activity;
		this.outbox = outbox;
		this.storage = storage;
		this.clock = clock;
	}

	/** The owner reports a transfer. A reference is accepted once across all businesses. */
	@Transactional
	public PaymentView submit(UUID invoiceId, SubmitInput in, MultipartFile file, String requestKey) {
		SubscriptionInvoice invoice = invoices.lockById(invoiceId).orElseThrow(() -> ApiException.notFound("Invoice"));
		AccessContext ctx = access.require(invoice.getBusinessId(), Permissions.BILLING_MANAGE);
		UploadedFiles.Checked checked = file == null || file.isEmpty() ? null
				: UploadedFiles.check(file, UploadedFiles.PROOFS, MAX_PROOF_BYTES, "file");
		var key = new RequestKeys.Key(invoice.getBusinessId(), ctx.userId(), "business:" + invoice.getBusinessId(),
				"subscription-payment", requestKey);
		return requestKeys.once(key, new Keyed(invoiceId, in, checked == null ? null : sha256(checked.bytes())),
				PaymentView.class, () -> submit(invoice, ctx.userId(), in, checked));
	}

	private PaymentView submit(SubscriptionInvoice invoice, UUID userId, SubmitInput in,
			UploadedFiles.Checked checked) {
		if (invoice.getState() != SubscriptionInvoice.State.OPEN) {
			throw ApiException.conflict("invoice_closed", "This invoice is " + invoice.getState().value() + ".");
		}
		String method = in.method() == null ? "" : in.method().strip();
		if (!METHODS.contains(method)) {
			throw ApiException.invalidField("method", "Choose GCash, Maya or bank transfer.");
		}
		String reference = in.reference() == null ? "" : in.reference().strip();
		if (reference.isEmpty() || reference.length() > 100) {
			throw ApiException.invalidField("reference", "Enter the reference number from your transfer.");
		}
		long due = invoice.getTotal() - payments.approvedTotal(invoice.getId());
		if (in.amount() <= 0 || in.amount() > due) {
			throw ApiException.invalidField("amount", "Enter the amount you sent, up to " + due / 100 + " pesos.");
		}
		if (payments.referenceUsed(method, reference)) {
			throw ApiException.conflict("duplicate_reference",
					"This reference was already submitted. Check the transfer before sending it again.");
		}
		Instant now = clock.instant();
		SubscriptionPayment payment = payments
			.saveAndFlush(new SubscriptionPayment(invoice, userId, method, reference, in.amount(), now));
		List<UUID> proofIds = List.of();
		if (checked != null) {
			String objectKey = "billing-proofs/" + invoice.getBusinessId() + "/" + payment.getId() + "."
					+ checked.extension();
			storage.write(objectKey, checked.bytes());
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
				@Override
				public void afterCompletion(int status) {
					if (status == STATUS_ROLLED_BACK) {
						storage.delete(objectKey);
					}
				}
			});
			proofIds = List.of(proofs
				.save(new BillingProof(invoice.getBusinessId(), payment.getId(), objectKey, checked.mimeType(), now))
				.getId());
		}
		outbox.add(invoice.getBusinessId(), "billing.payment_submitted", Map.of("invoiceId",
				invoice.getId().toString(), "paymentId", payment.getId().toString(), "amount", payment.getAmount()));
		return PaymentView.of(payment, proofIds);
	}

	/** Submitted payments waiting for the platform team, oldest first. */
	@Transactional(readOnly = true)
	public List<QueueItem> queue() {
		CurrentUser.requirePlatformAdmin();
		List<SubscriptionPayment> waiting = payments.findByStateOrderBySubmittedAt(SubscriptionPayment.State.SUBMITTED);
		if (waiting.isEmpty()) {
			return List.of();
		}
		Map<UUID, InvoiceView> byInvoice = new HashMap<>();
		invoiceService.views(invoices.findAllById(waiting.stream().map(SubscriptionPayment::getInvoiceId).toList()))
			.forEach(v -> byInvoice.put(v.id(), v));
		return waiting.stream().map(p -> {
			InvoiceView invoice = byInvoice.get(p.getInvoiceId());
			PaymentView view = invoice.payments().stream().filter(x -> x.id().equals(p.getId())).findFirst().orElseThrow();
			return new QueueItem(view, invoice.businessId(), invoice.businessName(), invoice.number(), invoice.total(),
					invoice.due());
		}).toList();
	}

	/**
	 * Approve issues a receipt; once verified money covers the invoice it is paid and the term starts (or extends)
	 * once. Reject needs a reason and frees the reference for a corrected submission.
	 */
	@Transactional
	public ReviewResult review(UUID paymentId, String decision, String reason) {
		VenoraPrincipal admin = CurrentUser.requirePlatformAdmin();
		SubscriptionPayment payment = payments.lockById(paymentId).orElseThrow(() -> ApiException.notFound("Payment"));
		SubscriptionInvoice invoice = invoices.lockById(payment.getInvoiceId()).orElseThrow();
		Subscription s = subscriptions.lockById(invoice.getSubscriptionId()).orElseThrow();
		Instant now = clock.instant();
		String businessName = businesses.get(invoice.getBusinessId()).name();
		Map<String, Object> payload = new HashMap<>();
		payload.put("invoiceId", invoice.getId().toString());
		payload.put("number", invoice.getNumber());
		payload.put("amount", payment.getAmount());
		payload.put("method", payment.getMethod());
		payload.put("reference", payment.getReference());
		payload.put("businessName", businessName);
		switch (decision == null ? "" : decision) {
			case "approve" -> {
				locks.lock("billing:receipt-number", RECEIPT_LOCK);
				payment.approve(admin.userId(), payments.maxReceiptSeq() + 1, now);
				payments.flush();
				long verified = payments.approvedTotal(invoice.getId());
				boolean activated = false;
				if (invoice.getState() == SubscriptionInvoice.State.OPEN && verified >= invoice.getTotal()) {
					invoice.markPaid(now);
					activate(s, invoice, admin.userId(), payment, now);
					activated = true;
				}
				activity.record(invoice.getBusinessId(), "billing.payment_approved", "subscription_payment",
						payment.getId(), Map.of("state", "submitted"),
						Map.of("state", "approved", "receiptNo", payment.getReceiptNo()), null);
				payload.put("receiptNo", payment.getReceiptNo());
				payload.put("planName", plans.get(s.getPlanId()).name());
				if (s.getTermEnd() != null) {
					payload.put("termEnd", s.getTermEnd().toString());
				}
				payload.put("activated", activated);
				outbox.add(invoice.getBusinessId(), "billing.payment_approved", payload);
				return new ReviewResult(payment.getId(), "approved", payment.getReceiptNo(), invoice.getState().value(),
						Math.max(0, invoice.getTotal() - verified), s.getState().name().toLowerCase(), s.getTermEnd());
			}
			case "reject" -> {
				if (reason == null || reason.isBlank()) {
					throw ApiException.invalidField("reason", "Say why the payment could not be verified.");
				}
				payment.reject(admin.userId(), reason.strip(), now);
				activity.record(invoice.getBusinessId(), "billing.payment_rejected", "subscription_payment",
						payment.getId(), Map.of("state", "submitted"), Map.of("state", "rejected"), reason.strip());
				payload.put("reason", reason.strip());
				outbox.add(invoice.getBusinessId(), "billing.payment_rejected", payload);
				long verified = payments.approvedTotal(invoice.getId());
				return new ReviewResult(payment.getId(), "rejected", null, invoice.getState().value(),
						Math.max(0, invoice.getTotal() - verified), s.getState().name().toLowerCase(), s.getTermEnd());
			}
			default -> throw ApiException.invalidField("decision", "Use approve or reject.");
		}
	}

	private void activate(Subscription s, SubscriptionInvoice invoice, UUID adminId, SubscriptionPayment payment,
			Instant now) {
		Subscription.State from = s.getState();
		var plan = plans.get(invoice.getPlanId());
		Instant start = BillingTerms.nextStart(s, now, plan.graceDays());
		Instant end = BillingTerms.end(start);
		s.changePlan(invoice.getPlanId());
		s.startTerm(start, end);
		Map<String, Object> details = new HashMap<>();
		details.put("invoiceId", invoice.getId().toString());
		details.put("invoiceNumber", invoice.getNumber());
		details.put("receiptNo", payment.getReceiptNo());
		details.put("termStart", start.toString());
		details.put("termEnd", end.toString());
		history.save(new SubscriptionEvent(s, adminId, from, "Invoice " + invoice.getNumber() + " paid", now, details));
	}

	/** The screenshot, for the business's owners or the platform team. */
	@Transactional(readOnly = true)
	public ProofContent proof(UUID proofId) {
		BillingProof proof = proofs.findById(proofId).orElseThrow(() -> ApiException.notFound("Proof"));
		if (!CurrentUser.require().platformAdmin()) {
			access.require(proof.getBusinessId(), Permissions.BILLING_MANAGE);
		}
		return new ProofContent(storage.read(proof.getObjectKey()), proof.getMimeType());
	}

	private static String sha256(byte[] bytes) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	record Keyed(UUID invoiceId, SubmitInput input, String fileDigest) {
	}

	/** @param amount centavos */
	public record SubmitInput(String method, String reference, long amount) {
	}

	public record QueueItem(PaymentView payment, UUID businessId, String businessName, String invoiceNumber,
			long invoiceTotal, long invoiceDue) {
	}

	public record ReviewResult(UUID paymentId, String state, String receiptNo, String invoiceState, long invoiceDue,
			String subscriptionState, Instant termEnd) {
	}

	public record ProofContent(byte[] bytes, String mimeType) {
	}

}
