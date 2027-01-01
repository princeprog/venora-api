package com.venora.api.billing.web;

import java.util.List;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.venora.api.billing.application.BillingPaymentService;
import com.venora.api.billing.application.BillingPaymentService.ProofContent;
import com.venora.api.billing.application.BillingPaymentService.QueueItem;
import com.venora.api.billing.application.BillingPaymentService.ReviewResult;
import com.venora.api.billing.application.BillingPaymentService.SubmitInput;
import com.venora.api.billing.application.InvoiceService;
import com.venora.api.billing.application.InvoiceService.InvoiceView;
import com.venora.api.billing.application.InvoiceService.PaymentView;
import com.venora.api.billing.application.SubscriptionService;
import com.venora.api.billing.application.SubscriptionService.HistoryItem;
import com.venora.api.billing.application.SubscriptionService.SubscriptionView;
import com.venora.api.platform.application.RequestKeys;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** The business pays Venora. Owners manage it; the platform team verifies payments. */
@Tag(name = "Subscription billing")
@RestController
@RequestMapping("/api/v1")
class BillingController {

	private final InvoiceService invoices;

	private final BillingPaymentService payments;

	private final SubscriptionService subscriptions;

	BillingController(InvoiceService invoices, BillingPaymentService payments, SubscriptionService subscriptions) {
		this.invoices = invoices;
		this.payments = payments;
		this.subscriptions = subscriptions;
	}

	@GetMapping("/businesses/{businessId}/invoices")
	InvoiceList list(@PathVariable UUID businessId) {
		return new InvoiceList(invoices.forOwner(businessId), invoices.instructions());
	}

	/** Returns the open invoice, or issues the next term's invoice at the current plan price. */
	@PostMapping("/businesses/{businessId}/invoices")
	InvoiceView issue(@PathVariable UUID businessId) {
		return invoices.issueForOwner(businessId);
	}

	@PostMapping(path = "/invoices/{invoiceId}/payments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@ResponseStatus(HttpStatus.CREATED)
	PaymentView submit(@PathVariable UUID invoiceId,
			@RequestHeader(name = RequestKeys.HEADER, required = false) String requestKey, @RequestParam String method,
			@RequestParam long amount, @RequestParam String reference,
			@RequestPart(required = false) MultipartFile file) {
		return payments.submit(invoiceId, new SubmitInput(method, reference, amount), file, requestKey);
	}

	@GetMapping("/billing-proofs/{proofId}")
	ResponseEntity<byte[]> proof(@PathVariable UUID proofId) {
		ProofContent proof = payments.proof(proofId);
		return ResponseEntity.ok()
			.contentType(MediaType.parseMediaType(proof.mimeType()))
			.cacheControl(CacheControl.noStore().cachePrivate())
			.header(HttpHeaders.CONTENT_DISPOSITION, "inline")
			.header("X-Content-Type-Options", "nosniff")
			.body(proof.bytes());
	}

	@PostMapping("/businesses/{businessId}/subscription/cancel")
	SubscriptionView cancel(@PathVariable UUID businessId, @Valid @RequestBody(required = false) ReasonRequest request) {
		return subscriptions.cancel(businessId, request == null ? null : request.reason());
	}

	@PostMapping("/businesses/{businessId}/subscription/resume")
	SubscriptionView resume(@PathVariable UUID businessId) {
		return subscriptions.resume(businessId);
	}

	@PutMapping("/businesses/{businessId}/subscription/plan")
	SubscriptionView changePlan(@PathVariable UUID businessId, @Valid @RequestBody PlanRequest request) {
		return subscriptions.changePlan(businessId, request.planCode());
	}

	@GetMapping("/businesses/{businessId}/subscription/history")
	List<HistoryItem> history(@PathVariable UUID businessId) {
		return subscriptions.history(businessId);
	}

	@GetMapping("/admin/invoices")
	List<InvoiceView> adminInvoices(@RequestParam(required = false) UUID businessId,
			@RequestParam(required = false) String state) {
		return invoices.forAdmin(businessId, state);
	}

	@GetMapping("/admin/subscription-payments")
	List<QueueItem> queue() {
		return payments.queue();
	}

	@PostMapping("/admin/subscription-payments/{paymentId}/review")
	ReviewResult review(@PathVariable UUID paymentId, @Valid @RequestBody ReviewRequest request) {
		return payments.review(paymentId, request.decision(), request.reason());
	}

	@PostMapping("/admin/businesses/{businessId}/subscription/suspend")
	SubscriptionView suspend(@PathVariable UUID businessId, @Valid @RequestBody ReasonRequest request) {
		return subscriptions.suspend(businessId, request.reason());
	}

	@PostMapping("/admin/businesses/{businessId}/subscription/unsuspend")
	SubscriptionView unsuspend(@PathVariable UUID businessId, @Valid @RequestBody ReasonRequest request) {
		return subscriptions.unsuspend(businessId, request.reason());
	}

	@GetMapping("/admin/businesses/{businessId}/subscription/history")
	List<HistoryItem> adminHistory(@PathVariable UUID businessId) {
		return subscriptions.history(businessId);
	}

	record InvoiceList(List<InvoiceView> invoices, String instructions) {
	}

	record ReasonRequest(@Size(max = 500) String reason) {
	}

	record PlanRequest(@NotBlank String planCode) {
	}

	record ReviewRequest(@NotBlank String decision, @Size(max = 500) String reason) {
	}

}
