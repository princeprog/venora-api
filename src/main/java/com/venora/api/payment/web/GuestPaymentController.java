package com.venora.api.payment.web;

import java.time.Duration;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.venora.api.payment.application.PaymentService;
import com.venora.api.payment.application.PaymentService.AttemptView;
import com.venora.api.payment.application.PaymentService.GuestMoney;
import com.venora.api.payment.application.PaymentService.ProofInput;
import com.venora.api.platform.application.RequestKeys;
import com.venora.api.shared.ratelimit.RateLimiter;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;

/** The guest's payment pages, reached through their private link. No account needed. */
@Tag(name = "Guest booking")
@RestController
@RequestMapping("/api/v1")
class GuestPaymentController {

	private final PaymentService payments;

	private final RateLimiter limiter;

	GuestPaymentController(PaymentService payments, RateLimiter limiter) {
		this.payments = payments;
		this.limiter = limiter;
	}

	/** Uploads transfer proof. Returns the attempt; the amount counts only after staff approve it. */
	@PostMapping(path = "/checkout/{token}/proofs", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@ResponseStatus(HttpStatus.CREATED)
	AttemptView proof(@PathVariable String token,
			@RequestHeader(name = RequestKeys.HEADER, required = false) String requestKey,
			@RequestParam String method, @RequestParam long amount, @RequestParam String reference,
			@RequestPart MultipartFile file, HttpServletRequest http) {
		limiter.check("proof:" + http.getRemoteAddr(), 20, Duration.ofHours(1));
		AttemptView view = payments.submitGuestProof(token, new ProofInput(method, amount, reference), file,
				requestKey);
		return new AttemptView(view.id(), null, view.bookingReference(), view.bookingState(), null, view.startsAt(),
				view.method(), view.reference(), view.amount(), view.state(), view.late(), view.submittedAt(), null,
				null, java.util.List.of());
	}

	@GetMapping("/booking-links/{token}/payments")
	GuestMoney money(@PathVariable String token) {
		return payments.guestMoney(token);
	}

}
