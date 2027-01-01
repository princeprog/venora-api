package com.venora.api.payment.web;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.venora.api.payment.application.AdjustmentService;
import com.venora.api.payment.application.AdjustmentService.AdjustmentView;
import com.venora.api.payment.application.PaymentService;
import com.venora.api.payment.application.PaymentService.AttemptView;
import com.venora.api.payment.application.PaymentService.BookingMoney;
import com.venora.api.payment.application.PaymentService.DeskPayment;
import com.venora.api.payment.application.PaymentService.PaymentResult;
import com.venora.api.payment.application.PaymentService.ProofContent;
import com.venora.api.payment.application.PaymentService.ProofInput;
import com.venora.api.payment.application.PaymentService.ReceiptView;
import com.venora.api.payment.application.PaymentService.ReviewResult;
import com.venora.api.payment.application.RefundService;
import com.venora.api.payment.application.RefundService.RefundInput;
import com.venora.api.payment.application.RefundService.RefundView;
import com.venora.api.payment.application.ShiftService;
import com.venora.api.payment.application.ShiftService.Count;
import com.venora.api.payment.application.ShiftService.ShiftView;
import com.venora.api.platform.application.RequestKeys;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Staff money work: desk payments, proof review, receipts, adjustments, refunds and register shifts. */
@Tag(name = "Payments")
@RestController
@RequestMapping("/api/v1")
class PaymentController {

	private final PaymentService payments;

	private final RefundService refunds;

	private final AdjustmentService adjustments;

	private final ShiftService shifts;

	PaymentController(PaymentService payments, RefundService refunds, AdjustmentService adjustments,
			ShiftService shifts) {
		this.payments = payments;
		this.refunds = refunds;
		this.adjustments = adjustments;
		this.shifts = shifts;
	}

	@PostMapping("/bookings/{reservationId}/payments")
	@ResponseStatus(HttpStatus.CREATED)
	PaymentResult pay(@PathVariable UUID reservationId,
			@RequestHeader(name = RequestKeys.HEADER, required = false) String requestKey,
			@Valid @RequestBody DeskRequest request) {
		return payments.recordAtDesk(reservationId, new DeskPayment(request.method(), request.amount(),
				request.reference()), requestKey);
	}

	@PostMapping(path = "/bookings/{reservationId}/proofs", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@ResponseStatus(HttpStatus.CREATED)
	AttemptView staffProof(@PathVariable UUID reservationId,
			@RequestHeader(name = RequestKeys.HEADER, required = false) String requestKey,
			@RequestParam String method, @RequestParam long amount, @RequestParam String reference,
			@RequestPart MultipartFile file) {
		return payments.submitStaffProof(reservationId, new ProofInput(method, amount, reference), file, requestKey);
	}

	@GetMapping("/bookings/{reservationId}/money")
	BookingMoney money(@PathVariable UUID reservationId) {
		return payments.money(reservationId);
	}

	@GetMapping("/businesses/{businessId}/payment-attempts")
	List<AttemptView> queue(@PathVariable UUID businessId, @RequestParam(required = false) UUID branchId) {
		return payments.queue(businessId, branchId);
	}

	@PostMapping("/payment-attempts/{attemptId}/review")
	ReviewResult review(@PathVariable UUID attemptId, @Valid @RequestBody ReviewRequest request) {
		return payments.review(attemptId, request.decision(), request.reason());
	}

	@GetMapping("/payment-proofs/{proofId}")
	ResponseEntity<byte[]> proof(@PathVariable UUID proofId) {
		ProofContent proof = payments.proof(proofId);
		return ResponseEntity.ok()
			.contentType(MediaType.parseMediaType(proof.mimeType()))
			.cacheControl(CacheControl.noStore().cachePrivate())
			.header(HttpHeaders.CONTENT_DISPOSITION, "inline")
			.header("X-Content-Type-Options", "nosniff")
			.body(proof.bytes());
	}

	@GetMapping("/payments/{paymentId}/receipt")
	ReceiptView receipt(@PathVariable UUID paymentId) {
		return payments.receipt(paymentId);
	}

	@PostMapping("/bookings/{reservationId}/adjustments")
	@ResponseStatus(HttpStatus.CREATED)
	AdjustmentView adjust(@PathVariable UUID reservationId, @Valid @RequestBody AdjustmentRequest request) {
		return adjustments.add(reservationId, request.kind(), request.amount(), request.reason());
	}

	@PostMapping("/bookings/{reservationId}/refunds")
	@ResponseStatus(HttpStatus.CREATED)
	RefundView requestRefund(@PathVariable UUID reservationId,
			@RequestHeader(name = RequestKeys.HEADER, required = false) String requestKey,
			@Valid @RequestBody RefundRequest request) {
		return refunds.request(reservationId, new RefundInput(request.paymentId(), request.amount(),
				request.recipientRef(), request.reason()), requestKey);
	}

	@GetMapping("/businesses/{businessId}/refunds")
	List<RefundView> refunds(@PathVariable UUID businessId, @RequestParam(required = false) UUID branchId,
			@RequestParam(required = false) String state) {
		return refunds.list(businessId, branchId, state);
	}

	@PostMapping("/refunds/{refundId}/approve")
	RefundView approve(@PathVariable UUID refundId, @Valid @RequestBody NoteRequest request) {
		return refunds.approve(refundId, request.note());
	}

	@PostMapping("/refunds/{refundId}/reject")
	RefundView reject(@PathVariable UUID refundId, @Valid @RequestBody NoteRequest request) {
		return refunds.reject(refundId, request.note());
	}

	@PostMapping("/refunds/{refundId}/complete")
	RefundView complete(@PathVariable UUID refundId,
			@RequestHeader(name = RequestKeys.HEADER, required = false) String requestKey,
			@Valid @RequestBody CompleteRequest request) {
		return refunds.complete(refundId, request.reference(), requestKey);
	}

	@PostMapping("/refunds/{refundId}/fail")
	RefundView fail(@PathVariable UUID refundId, @Valid @RequestBody NoteRequest request) {
		return refunds.fail(refundId, request.note());
	}

	@PostMapping("/businesses/{businessId}/shifts")
	@ResponseStatus(HttpStatus.CREATED)
	ShiftView openShift(@PathVariable UUID businessId, @Valid @RequestBody OpenShiftRequest request) {
		return shifts.open(businessId, request.branchId(), request.openingCash());
	}

	@GetMapping("/businesses/{businessId}/shifts/current")
	ResponseEntity<ShiftView> currentShift(@PathVariable UUID businessId, @RequestParam UUID branchId) {
		return shifts.current(businessId, branchId).map(ResponseEntity::ok)
			.orElseGet(() -> ResponseEntity.noContent().build());
	}

	@GetMapping("/businesses/{businessId}/shifts")
	List<ShiftView> shifts(@PathVariable UUID businessId, @RequestParam UUID branchId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
		return shifts.list(businessId, branchId, from, to);
	}

	@PostMapping("/shifts/{shiftId}/close")
	ShiftView closeShift(@PathVariable UUID shiftId, @Valid @RequestBody CloseShiftRequest request) {
		return shifts.close(shiftId, request.counts());
	}

	@PostMapping("/shifts/{shiftId}/review")
	ShiftView reviewShift(@PathVariable UUID shiftId) {
		return shifts.review(shiftId);
	}

	/** {@code amount} in centavos. */
	record DeskRequest(@NotBlank String method, long amount, @Size(max = 100) String reference) {
	}

	record ReviewRequest(@NotBlank String decision, @Size(max = 500) String reason) {
	}

	record AdjustmentRequest(@NotBlank String kind, long amount, @Size(max = 500) String reason) {
	}

	record RefundRequest(@NotNull UUID paymentId, long amount, @Size(max = 200) String recipientRef,
			@Size(max = 500) String reason) {
	}

	record NoteRequest(@Size(max = 500) String note) {
	}

	record CompleteRequest(@Size(max = 100) String reference) {
	}

	record OpenShiftRequest(@NotNull UUID branchId, long openingCash) {
	}

	record CloseShiftRequest(@Size(max = 4) List<Count> counts) {
	}

}
