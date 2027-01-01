package com.venora.api.booking.web;

import java.time.Instant;
import java.time.LocalDateTime;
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

import com.venora.api.booking.application.BlockService;
import com.venora.api.booking.application.BlockService.BlockInput;
import com.venora.api.booking.application.BlockService.BlockView;
import com.venora.api.booking.application.BookingViews.ReservationView;
import com.venora.api.booking.application.HoldService;
import com.venora.api.booking.application.HoldService.DeskBooking;
import com.venora.api.booking.application.HoldService.HoldResult;
import com.venora.api.booking.application.ReservationQueries;
import com.venora.api.booking.application.TestBookingService;
import com.venora.api.booking.application.TestBookingService.TestResult;
import com.venora.api.platform.application.RequestKeys;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Front desk bookings, the reservation list, closures and the setup test. */
@Tag(name = "Bookings")
@RestController
@RequestMapping("/api/v1/businesses/{businessId}")
class StaffBookingController {

	private final HoldService holds;

	private final ReservationQueries queries;

	private final BlockService blocks;

	private final TestBookingService tests;

	StaffBookingController(HoldService holds, ReservationQueries queries, BlockService blocks,
			TestBookingService tests) {
		this.holds = holds;
		this.queries = queries;
		this.blocks = blocks;
		this.tests = tests;
	}

	@PostMapping("/bookings")
	@ResponseStatus(HttpStatus.CREATED)
	HoldResult book(@PathVariable UUID businessId,
			@RequestHeader(name = RequestKeys.HEADER, required = false) String requestKey,
			@Valid @RequestBody DeskRequest request) {
		return holds.bookAtDesk(businessId, new DeskBooking(request.quoteId(), request.source(), request.name(),
				request.email(), request.phone(), request.staffNote()), requestKey);
	}

	@GetMapping("/reservations")
	List<ReservationView> reservations(@PathVariable UUID businessId, @RequestParam(required = false) UUID branchId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
			@RequestParam(required = false) String state) {
		return queries.list(businessId, branchId, from, to, state);
	}

	@GetMapping("/reservations/{reservationId}")
	ReservationView reservation(@PathVariable UUID businessId, @PathVariable UUID reservationId) {
		return queries.get(businessId, reservationId);
	}

	@GetMapping("/blocks")
	List<BlockView> blocks(@PathVariable UUID businessId, @RequestParam UUID branchId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
		return blocks.list(businessId, branchId, from, to);
	}

	@PostMapping("/blocks")
	@ResponseStatus(HttpStatus.CREATED)
	BlockView block(@PathVariable UUID businessId, @Valid @RequestBody BlockRequest request) {
		return blocks.create(businessId, new BlockInput(request.branchId(), request.spaceIds(), request.startsAt(),
				request.endsAt(), request.reason()));
	}

	@PostMapping("/blocks/{blockId}/cancel")
	BlockView cancelBlock(@PathVariable UUID businessId, @PathVariable UUID blockId,
			@Valid @RequestBody ReasonRequest request) {
		return blocks.cancel(businessId, blockId, request.reason());
	}

	@PostMapping("/setup/test-booking")
	TestResult testBooking(@PathVariable UUID businessId, @Valid @RequestBody TestRequest request) {
		return tests.run(businessId, request.spaceId());
	}

	record DeskRequest(@NotNull UUID quoteId, @NotBlank String source, @NotBlank @Size(max = 120) String name,
			@Size(max = 254) String email, @Size(max = 30) String phone, @Size(max = 1000) String staffNote) {
	}

	/** Local date-times in the branch time zone. */
	record BlockRequest(@NotNull UUID branchId, @NotEmpty List<UUID> spaceIds, @NotNull LocalDateTime startsAt,
			@NotNull LocalDateTime endsAt, @NotBlank @Size(max = 200) String reason) {
	}

	record ReasonRequest(@Size(max = 500) String reason) {
	}

	record TestRequest(@NotNull UUID spaceId) {
	}

}
