package com.venora.api.booking.web;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.venora.api.booking.application.AvailabilityService;
import com.venora.api.booking.application.AvailabilityService.DayView;
import com.venora.api.booking.application.BookingViews.GuestBookingView;
import com.venora.api.booking.application.ContactCheckService;
import com.venora.api.booking.application.ContactCheckService.CheckStarted;
import com.venora.api.booking.application.ContactCheckService.CheckVerified;
import com.venora.api.booking.application.GuestChangeService;
import com.venora.api.booking.application.GuestChangeService.CancelByGuest;
import com.venora.api.booking.application.GuestChangeService.RecoveredLink;
import com.venora.api.booking.application.HoldService;
import com.venora.api.booking.application.HoldService.HoldResult;
import com.venora.api.booking.application.HoldService.OnlineHold;
import com.venora.api.booking.application.QuoteService;
import com.venora.api.booking.application.QuoteService.ExtraChoice;
import com.venora.api.booking.application.QuoteService.QuoteInput;
import com.venora.api.booking.application.QuoteService.QuoteView;
import com.venora.api.booking.application.ReservationQueries;
import com.venora.api.platform.application.RequestKeys;
import com.venora.api.shared.ratelimit.RateLimiter;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Guest booking without an account: availability, quote, contact check, hold and the private link. */
@Tag(name = "Guest booking")
@RestController
@RequestMapping("/api/v1")
class PublicBookingController {

	private final AvailabilityService availability;

	private final QuoteService quotes;

	private final ContactCheckService checks;

	private final HoldService holds;

	private final ReservationQueries queries;

	private final GuestChangeService changes;

	private final RateLimiter limiter;

	PublicBookingController(AvailabilityService availability, QuoteService quotes, ContactCheckService checks,
			HoldService holds, ReservationQueries queries, GuestChangeService changes, RateLimiter limiter) {
		this.changes = changes;
		this.availability = availability;
		this.quotes = quotes;
		this.checks = checks;
		this.holds = holds;
		this.queries = queries;
		this.limiter = limiter;
	}

	@GetMapping("/spaces/{spaceId}/availability")
	DayView availability(@PathVariable UUID spaceId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
			@RequestParam int durationMin) {
		return availability.day(spaceId, date, durationMin);
	}

	@PostMapping("/quotes")
	@ResponseStatus(HttpStatus.CREATED)
	QuoteView quote(@Valid @RequestBody QuoteRequest request, HttpServletRequest http) {
		limiter.check("quote:" + http.getRemoteAddr(), 120, Duration.ofHours(1));
		return quotes.create(new QuoteInput(request.spaceId(), request.date(), request.start(), request.durationMin(),
				request.extras() == null ? List.of() : request.extras(), request.voucherCode(), request.contactCheckId(),
				request.customerId()));
	}

	@GetMapping("/quotes/{quoteId}")
	QuoteView getQuote(@PathVariable UUID quoteId) {
		return quotes.get(quoteId);
	}

	@PostMapping("/contact-checks")
	@ResponseStatus(HttpStatus.CREATED)
	CheckStarted startCheck(@Valid @RequestBody CheckRequest request, HttpServletRequest http) {
		return checks.start(request.slug(), request.channel(), request.destination(), http.getRemoteAddr());
	}

	@PostMapping("/contact-checks/{checkId}/verify")
	CheckVerified verifyCheck(@PathVariable UUID checkId, @Valid @RequestBody VerifyRequest request) {
		return checks.verify(checkId, request.code());
	}

	@PostMapping("/holds")
	@ResponseStatus(HttpStatus.CREATED)
	HoldResult hold(@RequestHeader(name = RequestKeys.HEADER, required = false) String requestKey,
			@Valid @RequestBody HoldRequest request, HttpServletRequest http) {
		limiter.check("hold:" + http.getRemoteAddr(), 30, Duration.ofHours(1));
		return holds.holdOnline(new OnlineHold(request.quoteId(), request.contactCheckId(), request.name(),
				Boolean.TRUE.equals(request.acceptTerms())), requestKey);
	}

	@GetMapping("/checkout/{token}")
	GuestBookingView checkout(@PathVariable String token) {
		return queries.byLink(token);
	}

	@GetMapping("/booking-links/{token}")
	GuestBookingView booking(@PathVariable String token) {
		return queries.byLink(token);
	}

	/**
	 * Sends a code to the contact saved on the booking; verify it with {@code /contact-checks/{id}/verify}. The
	 * verified check allows one cancellation or one change request.
	 */
	@PostMapping({ "/booking-links/{token}/cancel-code", "/booking-links/{token}/change-code" })
	@ResponseStatus(HttpStatus.CREATED)
	CheckStarted cancelCode(@PathVariable String token) {
		return changes.startCancel(token);
	}

	@PostMapping("/booking-links/{token}/cancel")
	CancelByGuest cancel(@PathVariable String token, @Valid @RequestBody GuestCancelRequest request) {
		return changes.cancel(token, request.contactCheckId(), request.reason(),
				Boolean.TRUE.equals(request.andLaterDates()));
	}

	/** Always answers the same way; a code is sent only when the reference and contact match. */
	@PostMapping("/booking-links/recover")
	@ResponseStatus(HttpStatus.CREATED)
	CheckStarted recover(@Valid @RequestBody RecoverRequest request, HttpServletRequest http) {
		return changes.startRecovery(request.slug(), request.reference(), request.destination(), http.getRemoteAddr());
	}

	@PostMapping("/booking-links/recover/{checkId}")
	RecoveredLink recovered(@PathVariable UUID checkId, @Valid @RequestBody RecoveredRequest request) {
		return changes.completeRecovery(checkId, request.reference());
	}

	/** {@code andLaterDates} also cancels the later dates of a repeat booking that have not started. */
	record GuestCancelRequest(@NotNull UUID contactCheckId, @Size(max = 500) String reason, Boolean andLaterDates) {
	}

	record RecoverRequest(@NotBlank @Size(max = 80) String slug, @NotBlank @Size(max = 20) String reference,
			@NotBlank @Size(max = 254) String destination) {
	}

	record RecoveredRequest(@NotBlank @Size(max = 20) String reference) {
	}

	/**
	 * {@code contactCheckId}: the guest's verified check, so their membership applies; {@code customerId}: a guest
	 * picked by staff. {@code voucherCode}: a discount code.
	 */
	record QuoteRequest(@NotNull UUID spaceId, @NotNull LocalDate date, @NotNull LocalTime start,
			@Min(5) @Max(1440) int durationMin, @Size(max = 20) List<ExtraChoice> extras,
			@Size(max = 40) String voucherCode, UUID contactCheckId, UUID customerId) {
	}

	record CheckRequest(@NotBlank @Size(max = 80) String slug, @NotBlank String channel,
			@NotBlank @Size(max = 254) String destination) {
	}

	record VerifyRequest(@NotBlank @Size(max = 10) String code) {
	}

	record HoldRequest(@NotNull UUID quoteId, @NotNull UUID contactCheckId, @NotBlank @Size(max = 120) String name,
			Boolean acceptTerms) {
	}

}
