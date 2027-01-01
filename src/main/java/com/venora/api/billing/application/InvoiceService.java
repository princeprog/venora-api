package com.venora.api.billing.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.billing.application.PlanService.PlanView;
import com.venora.api.billing.domain.BillingProof;
import com.venora.api.billing.domain.BillingProofRepository;
import com.venora.api.billing.domain.Subscription;
import com.venora.api.billing.domain.SubscriptionInvoice;
import com.venora.api.billing.domain.SubscriptionInvoiceRepository;
import com.venora.api.billing.domain.SubscriptionLine;
import com.venora.api.billing.domain.SubscriptionLineRepository;
import com.venora.api.billing.domain.SubscriptionPayment;
import com.venora.api.billing.domain.SubscriptionPaymentRepository;
import com.venora.api.billing.domain.SubscriptionRepository;
import com.venora.api.business.application.BusinessService;
import com.venora.api.business.application.BusinessService.BusinessView;
import com.venora.api.platform.application.Outbox;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.persistence.AdvisoryLocks;
import com.venora.api.shared.security.CurrentUser;

/**
 * Invoices for what a business owes Venora. The price is frozen on the invoice lines when it is issued, so a later
 * plan version never changes it. Never mixed with guests' rental payments.
 */
@Service
public class InvoiceService {

	private static final UUID SEQUENCE_LOCK = new UUID(0, 1);

	private final SubscriptionRepository subscriptions;

	private final SubscriptionInvoiceRepository invoices;

	private final SubscriptionLineRepository lines;

	private final SubscriptionPaymentRepository payments;

	private final BillingProofRepository proofs;

	private final PlanService plans;

	private final BusinessAccess access;

	private final BusinessService businesses;

	private final AdvisoryLocks locks;

	private final Outbox outbox;

	private final Clock clock;

	private final String instructions;

	InvoiceService(SubscriptionRepository subscriptions, SubscriptionInvoiceRepository invoices,
			SubscriptionLineRepository lines, SubscriptionPaymentRepository payments, BillingProofRepository proofs,
			PlanService plans, BusinessAccess access, BusinessService businesses, AdvisoryLocks locks, Outbox outbox,
			Clock clock, @Value("${venora.billing.instructions:Send the amount by GCash, Maya or bank transfer to "
					+ "the Venora account shared with you at onboarding, then submit the reference here. "
					+ "The platform team verifies it, usually within one business day.}") String instructions) {
		this.subscriptions = subscriptions;
		this.invoices = invoices;
		this.lines = lines;
		this.payments = payments;
		this.proofs = proofs;
		this.plans = plans;
		this.access = access;
		this.businesses = businesses;
		this.locks = locks;
		this.outbox = outbox;
		this.clock = clock;
		this.instructions = instructions;
	}

	/** The owner's invoice for the next term: the open one, or a new one at the current plan's price. */
	@Transactional
	public InvoiceView issueForOwner(UUID businessId) {
		access.require(businessId, Permissions.BILLING_MANAGE);
		Subscription s = subscriptions.lockOpen(businessId)
			.orElseThrow(() -> ApiException.conflict("business_not_active",
					"This business is not active yet. The platform team must approve its owner first."));
		SubscriptionInvoice invoice = invoices.findBySubscriptionIdAndState(s.getId(), SubscriptionInvoice.State.OPEN)
			.orElseGet(() -> issue(s, clock.instant()));
		return views(List.of(invoice)).getFirst();
	}

	@Transactional(readOnly = true)
	public List<InvoiceView> forOwner(UUID businessId) {
		access.require(businessId, Permissions.BILLING_MANAGE);
		return views(invoices.findByBusinessIdOrderByIssuedAtDesc(businessId));
	}

	@Transactional(readOnly = true)
	public List<InvoiceView> forAdmin(UUID businessId, String state) {
		CurrentUser.requirePlatformAdmin();
		if (businessId != null) {
			return views(invoices.findByBusinessIdOrderByIssuedAtDesc(businessId));
		}
		if (state != null && !state.isBlank()) {
			SubscriptionInvoice.State parsed = switch (state) {
				case "open" -> SubscriptionInvoice.State.OPEN;
				case "paid" -> SubscriptionInvoice.State.PAID;
				case "void" -> SubscriptionInvoice.State.VOID;
				default -> throw ApiException.invalidField("state", "Use open, paid or void.");
			};
			return views(invoices.findByStateOrderByIssuedAtDesc(parsed, Limit.of(200)));
		}
		return views(invoices.findAllByOrderByIssuedAtDesc(Limit.of(200)));
	}

	/** Where the owner sends money. */
	public String instructions() {
		return instructions;
	}

	/** Issues the next term's invoice. The caller holds the subscription's row lock. */
	@Transactional(propagation = Propagation.MANDATORY)
	SubscriptionInvoice issue(Subscription s, Instant now) {
		PlanView plan = plans.get(s.getPlanId());
		Instant start = BillingTerms.nextStart(s, now, plan.graceDays());
		Instant end = BillingTerms.end(start);
		locks.lock("billing:invoice-number", SEQUENCE_LOCK);
		long seq = invoices.maxSeq() + 1;
		SubscriptionInvoice.Kind kind = invoices.existsBySubscriptionIdAndState(s.getId(),
				SubscriptionInvoice.State.PAID) ? SubscriptionInvoice.Kind.RENEWAL : SubscriptionInvoice.Kind.FIRST;
		Instant due = start.isAfter(now) ? start : now.plus(Duration.ofDays(plan.graceDays()));
		LocalDate from = BillingTerms.date(start);
		LocalDate to = BillingTerms.date(end);
		SubscriptionInvoice invoice = invoices.save(new SubscriptionInvoice(s, plan.id(), seq, kind, from, to, now, due,
				plan.price()));
		lines.save(new SubscriptionLine(invoice, plan.id(), plan.name() + " plan, " + from + " to " + to, 1,
				plan.price()));
		BusinessView business = businesses.get(s.getBusinessId());
		Map<String, Object> payload = new HashMap<>();
		payload.put("invoiceId", invoice.getId().toString());
		payload.put("number", invoice.getNumber());
		payload.put("total", invoice.getTotal());
		payload.put("planName", plan.name());
		payload.put("periodStart", from.toString());
		payload.put("periodEnd", to.toString());
		payload.put("dueAt", due.toString());
		payload.put("businessName", business.name());
		outbox.add(s.getBusinessId(), "billing.invoice_issued", payload);
		return invoice;
	}

	/** Voids the open invoice, if any, so the next one uses the new terms. */
	@Transactional(propagation = Propagation.MANDATORY)
	void voidOpen(Subscription s, String reason) {
		invoices.findBySubscriptionIdAndState(s.getId(), SubscriptionInvoice.State.OPEN).ifPresent(invoice -> {
			if (payments.approvedTotal(invoice.getId()) == 0) {
				invoice.voidWith(reason);
			}
		});
	}

	List<InvoiceView> views(Collection<SubscriptionInvoice> list) {
		if (list.isEmpty()) {
			return List.of();
		}
		List<UUID> ids = list.stream().map(SubscriptionInvoice::getId).toList();
		Map<UUID, List<LineView>> linesBy = lines.findByInvoiceIdIn(ids)
			.stream()
			.collect(Collectors.groupingBy(SubscriptionLine::getInvoiceId,
					Collectors.mapping(LineView::of, Collectors.toList())));
		List<SubscriptionPayment> paid = payments.findByInvoiceIdInOrderBySubmittedAt(ids);
		Map<UUID, List<UUID>> proofsBy = paid.isEmpty() ? Map.of()
				: proofs.findBySubscriptionPaymentIdIn(paid.stream().map(SubscriptionPayment::getId).toList())
					.stream()
					.collect(Collectors.groupingBy(BillingProof::getSubscriptionPaymentId,
							Collectors.mapping(BillingProof::getId, Collectors.toList())));
		Map<UUID, List<PaymentView>> paymentsBy = paid.stream()
			.collect(Collectors.groupingBy(SubscriptionPayment::getInvoiceId, Collectors.mapping(
					p -> PaymentView.of(p, proofsBy.getOrDefault(p.getId(), List.of())), Collectors.toList())));
		Map<UUID, BusinessView> names = businesses
			.getAll(list.stream().map(SubscriptionInvoice::getBusinessId).collect(Collectors.toSet()));
		return list.stream().map(i -> {
			List<PaymentView> its = paymentsBy.getOrDefault(i.getId(), List.of());
			long approved = its.stream().filter(p -> p.state().equals("approved")).mapToLong(PaymentView::amount).sum();
			long waiting = its.stream().filter(p -> p.state().equals("submitted")).mapToLong(PaymentView::amount).sum();
			BusinessView b = names.get(i.getBusinessId());
			return new InvoiceView(i.getId(), i.getBusinessId(), b == null ? null : b.name(), i.getNumber(),
					i.getKind().value(), i.getState().value(), i.getPeriodStart(), i.getPeriodEnd(), i.getIssuedAt(),
					i.getDueAt(), i.getCurrency(), i.getTotal(), approved, waiting,
					i.getState() == SubscriptionInvoice.State.OPEN ? Math.max(0, i.getTotal() - approved) : 0,
					i.getPaidAt(), i.getVoidReason(), linesBy.getOrDefault(i.getId(), List.of()), its);
		}).toList();
	}

	/**
	 * Money is in centavos. {@code verified} counts approved payments only; {@code waiting} is submitted but not yet
	 * verified and adds nothing.
	 */
	public record InvoiceView(UUID id, UUID businessId, String businessName, String number, String kind, String state,
			LocalDate periodStart, LocalDate periodEnd, Instant issuedAt, Instant dueAt, String currency, long total,
			long verified, long waiting, long due, Instant paidAt, String voidReason, List<LineView> lines,
			List<PaymentView> payments) {
	}

	public record LineView(String description, int quantity, long unitPrice, long amount) {

		static LineView of(SubscriptionLine l) {
			return new LineView(l.getDescription(), l.getQuantity(), l.getUnitPrice(), l.getAmount());
		}

	}

	public record PaymentView(UUID id, UUID invoiceId, String method, String reference, long amount, String state,
			Instant submittedAt, Instant reviewedAt, String receiptNo, String reason, List<UUID> proofIds) {

		static PaymentView of(SubscriptionPayment p, List<UUID> proofIds) {
			return new PaymentView(p.getId(), p.getInvoiceId(), p.getMethod(), p.getReference(), p.getAmount(),
					p.getState().value(), p.getSubmittedAt(), p.getReviewedAt(), p.getReceiptNo(), p.getReason(),
					proofIds);
		}

	}

}
