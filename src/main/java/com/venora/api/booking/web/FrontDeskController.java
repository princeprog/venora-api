package com.venora.api.booking.web;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.venora.api.booking.application.BookingViews.ReservationView;
import com.venora.api.booking.application.FrontDeskService;
import com.venora.api.booking.application.FrontDeskService.CancelResult;
import com.venora.api.booking.application.FrontDeskService.CheckInResult;
import com.venora.api.booking.application.FrontDeskService.ExtendInput;
import com.venora.api.booking.application.FrontDeskService.HistoryEntry;
import com.venora.api.booking.application.FrontDeskService.MoveInput;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Actions on one booking. The business and branch come from the booking and are checked on every call. */
@Tag(name = "Front desk")
@RestController
@RequestMapping("/api/v1/bookings/{reservationId}")
class FrontDeskController {

	private final FrontDeskService desk;

	FrontDeskController(FrontDeskService desk) {
		this.desk = desk;
	}

	@PostMapping("/check-in")
	CheckInResult checkIn(@PathVariable UUID reservationId, @Valid @RequestBody(required = false) CheckInRequest request) {
		return desk.checkIn(reservationId, request == null ? null : request.reference());
	}

	@PostMapping("/complete")
	ReservationView complete(@PathVariable UUID reservationId, @Valid @RequestBody(required = false) CompleteRequest request) {
		return desk.complete(reservationId, request == null ? null : request.unpaidReason());
	}

	@PostMapping("/no-show")
	ReservationView noShow(@PathVariable UUID reservationId, @Valid @RequestBody(required = false) ReasonRequest request) {
		return desk.noShow(reservationId, request == null ? null : request.reason());
	}

	@PostMapping("/cancel")
	CancelResult cancel(@PathVariable UUID reservationId, @Valid @RequestBody CancelRequest request) {
		return desk.cancel(reservationId, request.reason(), Boolean.TRUE.equals(request.waiveFee()));
	}

	@PostMapping("/move")
	ReservationView move(@PathVariable UUID reservationId, @Valid @RequestBody MoveRequest request) {
		return desk.move(reservationId, new MoveInput(request.spaceId(), request.date(), request.start(),
				request.durationMin(), Boolean.TRUE.equals(request.consent()), request.reason()));
	}

	@PostMapping("/extend")
	ReservationView extend(@PathVariable UUID reservationId, @Valid @RequestBody ExtendRequest request) {
		return desk.extend(reservationId, new ExtendInput(request.minutes(), Boolean.TRUE.equals(request.consent()),
				request.reason()));
	}

	@PostMapping("/confirm-exception")
	ReservationView confirmException(@PathVariable UUID reservationId, @Valid @RequestBody ReasonRequest request) {
		return desk.confirmException(reservationId, request.reason());
	}

	@PutMapping("/note")
	ReservationView note(@PathVariable UUID reservationId, @Valid @RequestBody NoteRequest request) {
		return desk.note(reservationId, request.note());
	}

	@GetMapping("/history")
	List<HistoryEntry> history(@PathVariable UUID reservationId) {
		return desk.history(reservationId);
	}

	record CheckInRequest(@Size(max = 20) String reference) {
	}

	record CompleteRequest(@Size(max = 500) String unpaidReason) {
	}

	record ReasonRequest(@Size(max = 500) String reason) {
	}

	record CancelRequest(@Size(max = 500) String reason, Boolean waiveFee) {
	}

	/** Local date and time in the branch time zone. Without {@code spaceId} or {@code durationMin}, they stay. */
	record MoveRequest(UUID spaceId, @NotNull LocalDate date, @NotNull LocalTime start,
			@Min(5) @Max(1440) Integer durationMin, Boolean consent, @Size(max = 500) String reason) {
	}

	record ExtendRequest(@Min(1) @Max(240) int minutes, Boolean consent, @Size(max = 500) String reason) {
	}

	record NoteRequest(@Size(max = 1000) String note) {
	}

}
