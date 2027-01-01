package com.venora.api.booking.web;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.venora.api.booking.application.BookingViews.ReservationView;
import com.venora.api.booking.application.ChangeRequestService;
import com.venora.api.booking.application.ChangeRequestService.ChangeInput;
import com.venora.api.booking.application.ChangeRequestService.ChangePreview;
import com.venora.api.booking.application.ChangeRequestService.ChangeRequestView;
import com.venora.api.booking.application.ChangeRequestService.GuestChange;
import com.venora.api.booking.application.FrontDeskService;
import com.venora.api.booking.application.FrontDeskService.CheckInResult;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Guests ask to move a booking through its private link; staff approve or decline. Also the desk's QR scan. */
@Tag(name = "Change requests")
@RestController
@RequestMapping("/api/v1")
class ChangeRequestController {

	private final ChangeRequestService requests;

	private final FrontDeskService desk;

	ChangeRequestController(ChangeRequestService requests, FrontDeskService desk) {
		this.requests = requests;
		this.desk = desk;
	}

	@PostMapping("/booking-links/{token}/change-preview")
	ChangePreview preview(@PathVariable String token, @Valid @RequestBody ChangeRequestBody request) {
		return requests.preview(token, request.change());
	}

	@PostMapping("/booking-links/{token}/change-requests")
	@ResponseStatus(HttpStatus.CREATED)
	ChangeRequestView request(@PathVariable String token, @Valid @RequestBody GuestChangeRequest request) {
		return requests.request(token, new GuestChange(request.contactCheckId(),
				new ChangeInput(request.date(), request.start(), request.spaceId(), request.durationMin()),
				Boolean.TRUE.equals(request.consent()), request.reason()));
	}

	@GetMapping("/businesses/{businessId}/change-requests")
	List<ChangeRequestView> list(@PathVariable UUID businessId, @RequestParam UUID branchId) {
		return requests.list(businessId, branchId);
	}

	@PostMapping("/businesses/{businessId}/change-requests/{changeId}/approve")
	ReservationView approve(@PathVariable UUID businessId, @PathVariable UUID changeId) {
		return requests.approve(businessId, changeId);
	}

	@PostMapping("/businesses/{businessId}/change-requests/{changeId}/decline")
	ChangeRequestView decline(@PathVariable UUID businessId, @PathVariable UUID changeId,
			@Valid @RequestBody DeclineRequest request) {
		return requests.decline(businessId, changeId, request.reason());
	}

	/** The desk scans the QR code on the guest's booking page ({@code VENORA:<reference>}). */
	@PostMapping("/businesses/{businessId}/check-ins/scan")
	CheckInResult scan(@PathVariable UUID businessId, @Valid @RequestBody ScanRequest request) {
		return desk.scan(businessId, request.code());
	}

	record ChangeRequestBody(@NotNull LocalDate date, @NotNull LocalTime start, UUID spaceId,
			@Min(5) @Max(1440) Integer durationMin) {

		ChangeInput change() {
			return new ChangeInput(date, start, spaceId, durationMin);
		}

	}

	record GuestChangeRequest(@NotNull UUID contactCheckId, @NotNull LocalDate date, @NotNull LocalTime start,
			UUID spaceId, @Min(5) @Max(1440) Integer durationMin, Boolean consent, @Size(max = 500) String reason) {
	}

	record DeclineRequest(@NotBlank @Size(max = 500) String reason) {
	}

	record ScanRequest(@NotBlank @Size(max = 60) String code) {
	}

}
