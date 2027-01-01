package com.venora.api.booking.web;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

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

import com.venora.api.booking.application.HoldService.HoldResult;
import com.venora.api.booking.application.WaitlistService;
import com.venora.api.booking.application.WaitlistService.DeskJoin;
import com.venora.api.booking.application.WaitlistService.GuestEntryView;
import com.venora.api.booking.application.WaitlistService.GuestJoin;
import com.venora.api.booking.application.WaitlistService.Joined;
import com.venora.api.booking.application.WaitlistService.OfferView;
import com.venora.api.booking.application.WaitlistService.StaffEntryView;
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

/**
 * The waiting list: guests join for a taken time and answer an exclusive offer through private links; staff see the
 * queue of their branch, add callers and close requests.
 */
@Tag(name = "Waiting list")
@RestController
@RequestMapping("/api/v1")
class WaitlistController {

	private final WaitlistService waitlist;

	private final RateLimiter limiter;

	WaitlistController(WaitlistService waitlist, RateLimiter limiter) {
		this.waitlist = waitlist;
		this.limiter = limiter;
	}

	@PostMapping("/waitlist-entries")
	@ResponseStatus(HttpStatus.CREATED)
	Joined join(@Valid @RequestBody JoinRequest request, HttpServletRequest http) {
		limiter.check("waitlist:" + http.getRemoteAddr(), 30, Duration.ofHours(1));
		return waitlist.join(new GuestJoin(request.spaceId(), request.date(), request.start(), request.durationMin(),
				request.contactCheckId(), request.name(), request.note()));
	}

	@GetMapping("/waitlist-entries/{token}")
	GuestEntryView entry(@PathVariable String token) {
		return waitlist.entry(token);
	}

	@PostMapping("/waitlist-entries/{token}/leave")
	GuestEntryView leave(@PathVariable String token) {
		return waitlist.leave(token);
	}

	@GetMapping("/waitlist-offers/{token}")
	OfferView offer(@PathVariable String token) {
		return waitlist.offer(token);
	}

	@PostMapping("/waitlist-offers/{token}/accept")
	@ResponseStatus(HttpStatus.CREATED)
	HoldResult accept(@PathVariable String token,
			@RequestHeader(name = RequestKeys.HEADER, required = false) String requestKey,
			@RequestBody AcceptRequest request) {
		return waitlist.accept(token, Boolean.TRUE.equals(request.acceptTerms()), requestKey);
	}

	@PostMapping("/waitlist-offers/{token}/decline")
	OfferView decline(@PathVariable String token) {
		return waitlist.decline(token);
	}

	@GetMapping("/businesses/{businessId}/waitlist")
	List<StaffEntryView> list(@PathVariable UUID businessId, @RequestParam UUID branchId,
			@RequestParam(defaultValue = "false") boolean includeClosed) {
		return waitlist.list(businessId, branchId, includeClosed);
	}

	@PostMapping("/businesses/{businessId}/waitlist")
	@ResponseStatus(HttpStatus.CREATED)
	Joined add(@PathVariable UUID businessId, @Valid @RequestBody DeskJoinRequest request) {
		return waitlist.addAtDesk(businessId, new DeskJoin(request.spaceId(), request.date(), request.start(),
				request.durationMin(), request.name(), request.email(), request.phone(), request.note()));
	}

	@PostMapping("/businesses/{businessId}/waitlist/{entryId}/cancel")
	void cancel(@PathVariable UUID businessId, @PathVariable UUID entryId,
			@Valid @RequestBody ReasonRequest request) {
		waitlist.cancel(businessId, entryId, request.reason());
	}

	record JoinRequest(@NotNull UUID spaceId, @NotNull LocalDate date, @NotNull LocalTime start,
			@Min(5) @Max(1440) int durationMin, @NotNull UUID contactCheckId, @NotBlank @Size(max = 120) String name,
			@Size(max = 300) String note) {
	}

	record DeskJoinRequest(@NotNull UUID spaceId, @NotNull LocalDate date, @NotNull LocalTime start,
			@Min(5) @Max(1440) int durationMin, @NotBlank @Size(max = 120) String name,
			@Size(max = 254) String email, @Size(max = 40) String phone, @Size(max = 300) String note) {
	}

	record AcceptRequest(Boolean acceptTerms) {
	}

	record ReasonRequest(@NotBlank @Size(max = 500) String reason) {
	}

}
