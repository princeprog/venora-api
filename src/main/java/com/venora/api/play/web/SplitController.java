package com.venora.api.play.web;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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

import com.venora.api.platform.application.RequestKeys;
import com.venora.api.play.application.SplitService;
import com.venora.api.play.application.SplitService.CreatedShare;
import com.venora.api.play.application.SplitService.ShareInput;
import com.venora.api.play.application.SplitService.ShareProof;
import com.venora.api.play.application.SplitService.ShareView;
import com.venora.api.play.application.SplitService.SplitCreated;
import com.venora.api.play.application.SplitService.SplitRequest;
import com.venora.api.play.application.SplitService.SplitView;
import com.venora.api.play.application.SplitService.StaffShareView;
import com.venora.api.shared.ratelimit.RateLimiter;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Split payments. The organizer works from the booking's private link; each player from their share's link. Staff
 * see a booking's shares; a venue share's proof goes through the normal payment review.
 */
@Tag(name = "Split payments")
@RestController
@RequestMapping("/api/v1")
class SplitController {

	private final SplitService splits;

	private final RateLimiter limiter;

	SplitController(SplitService splits, RateLimiter limiter) {
		this.splits = splits;
		this.limiter = limiter;
	}

	@GetMapping("/booking-links/{token}/split")
	SplitView split(@PathVariable String token) {
		return splits.forOrganizer(token);
	}

	/** Each new share's link is in the response once. */
	@PostMapping("/booking-links/{token}/split")
	@ResponseStatus(HttpStatus.CREATED)
	SplitCreated create(@PathVariable String token, @Valid @RequestBody SplitBody body, HttpServletRequest http) {
		limiter.check("split:" + http.getRemoteAddr(), 60, Duration.ofHours(1));
		return splits.create(token, new SplitRequest(body.recipient(), body.shares()));
	}

	@PostMapping("/booking-links/{token}/split/{shareId}/cancel")
	SplitView cancel(@PathVariable String token, @PathVariable UUID shareId) {
		return splits.cancel(token, shareId);
	}

	@PostMapping("/booking-links/{token}/split/{shareId}/link")
	CreatedShare newLink(@PathVariable String token, @PathVariable UUID shareId) {
		return splits.newLink(token, shareId);
	}

	/** The organizer records that a player paid them (organizer shares only). */
	@PostMapping("/booking-links/{token}/split/{shareId}/received")
	SplitView received(@PathVariable String token, @PathVariable UUID shareId,
			@Valid @RequestBody ReceivedBody body) {
		return splits.receivedByOrganizer(token, shareId, body.payerName(), body.reference());
	}

	@GetMapping("/shares/{token}")
	ShareView share(@PathVariable String token) {
		return splits.share(token);
	}

	/** A player's transfer proof for a venue share; the amount is the share's. */
	@PostMapping(path = "/shares/{token}/proof", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@ResponseStatus(HttpStatus.CREATED)
	ShareView proof(@PathVariable String token,
			@RequestHeader(name = RequestKeys.HEADER, required = false) String requestKey,
			@RequestParam String payerName, @RequestParam String method, @RequestParam String reference,
			@RequestPart MultipartFile file, HttpServletRequest http) {
		limiter.check("proof:" + http.getRemoteAddr(), 20, Duration.ofHours(1));
		return splits.submitProof(token, new ShareProof(payerName, method, reference), file, requestKey);
	}

	@GetMapping("/businesses/{businessId}/bookings/{reservationId}/shares")
	List<StaffShareView> forStaff(@PathVariable UUID businessId, @PathVariable UUID reservationId) {
		return splits.forStaff(businessId, reservationId);
	}

	record SplitBody(@NotBlank String recipient, @Size(max = 30) List<@Valid ShareInput> shares) {
	}

	record ReceivedBody(@NotBlank @Size(max = 120) String payerName, @Size(max = 100) String reference) {
	}

}
