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
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.venora.api.booking.application.SeriesService;
import com.venora.api.booking.application.SeriesService.DeskSeries;
import com.venora.api.booking.application.SeriesService.FromBooking;
import com.venora.api.booking.application.SeriesService.GuestSeries;
import com.venora.api.booking.application.SeriesService.MoveFrom;
import com.venora.api.booking.application.SeriesService.Pattern;
import com.venora.api.booking.application.SeriesService.SeriesBooked;
import com.venora.api.booking.application.SeriesService.SeriesPreview;
import com.venora.api.booking.application.SeriesService.SeriesView;
import com.venora.api.platform.application.RequestKeys;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Repeat bookings: preview weekly dates, book the selected ones (each its own booking), and change "this and
 * future" bookings of a series at the desk. "This booking only" uses the single-booking endpoints.
 */
@Tag(name = "Repeat bookings")
@RestController
@RequestMapping("/api/v1")
class SeriesController {

	private final SeriesService series;

	SeriesController(SeriesService series) {
		this.series = series;
	}

	@PostMapping("/series/preview")
	SeriesPreview preview(@Valid @RequestBody PatternRequest request) {
		return series.preview(request.pattern());
	}

	@PostMapping("/series")
	@ResponseStatus(HttpStatus.CREATED)
	SeriesBooked book(@RequestHeader(name = RequestKeys.HEADER, required = false) String requestKey,
			@Valid @RequestBody GuestSeriesRequest request) {
		return series.bookOnline(new GuestSeries(request.pattern(), request.dates(), request.contactCheckId(),
				request.name(), Boolean.TRUE.equals(request.acceptTerms())), requestKey);
	}

	@PostMapping("/businesses/{businessId}/series/preview")
	SeriesPreview previewAtDesk(@PathVariable UUID businessId, @Valid @RequestBody PatternRequest request) {
		return series.previewAtDesk(businessId, request.pattern());
	}

	@PostMapping("/businesses/{businessId}/series")
	@ResponseStatus(HttpStatus.CREATED)
	SeriesBooked bookAtDesk(@PathVariable UUID businessId,
			@RequestHeader(name = RequestKeys.HEADER, required = false) String requestKey,
			@Valid @RequestBody DeskSeriesRequest request) {
		return series.bookAtDesk(businessId, new DeskSeries(request.pattern(), request.dates(), request.name(),
				request.email(), request.phone(), request.staffNote()), requestKey);
	}

	@GetMapping("/businesses/{businessId}/series/{seriesId}")
	SeriesView get(@PathVariable UUID businessId, @PathVariable UUID seriesId) {
		return series.get(businessId, seriesId);
	}

	@PostMapping("/businesses/{businessId}/series/{seriesId}/cancel")
	SeriesView cancelFrom(@PathVariable UUID businessId, @PathVariable UUID seriesId,
			@Valid @RequestBody CancelFromRequest request) {
		return series.cancelFrom(businessId, seriesId, new FromBooking(request.fromReservationId(), request.reason(),
				Boolean.TRUE.equals(request.waiveFee())));
	}

	@PostMapping("/businesses/{businessId}/series/{seriesId}/move")
	SeriesView moveFrom(@PathVariable UUID businessId, @PathVariable UUID seriesId,
			@Valid @RequestBody MoveFromRequest request) {
		return series.moveFrom(businessId, seriesId, new MoveFrom(request.fromReservationId(), request.spaceId(),
				request.start(), request.durationMin(), Boolean.TRUE.equals(request.consent()), request.reason()));
	}

	record PatternRequest(@NotNull UUID spaceId, @NotNull LocalDate date, @NotNull LocalDate untilDate,
			@NotNull LocalTime start, @Min(5) @Max(1440) int durationMin) {

		Pattern pattern() {
			return new Pattern(spaceId, date, untilDate, start, durationMin);
		}

	}

	record GuestSeriesRequest(@NotNull UUID spaceId, @NotNull LocalDate date, @NotNull LocalDate untilDate,
			@NotNull LocalTime start, @Min(5) @Max(1440) int durationMin,
			@NotEmpty @Size(max = SeriesService.MAX_DATES) List<@NotNull LocalDate> dates,
			@NotNull UUID contactCheckId, @NotBlank @Size(max = 120) String name, Boolean acceptTerms) {

		Pattern pattern() {
			return new Pattern(spaceId, date, untilDate, start, durationMin);
		}

	}

	record DeskSeriesRequest(@NotNull UUID spaceId, @NotNull LocalDate date, @NotNull LocalDate untilDate,
			@NotNull LocalTime start, @Min(5) @Max(1440) int durationMin,
			@NotEmpty @Size(max = SeriesService.MAX_DATES) List<@NotNull LocalDate> dates,
			@NotBlank @Size(max = 120) String name, @Size(max = 254) String email, @Size(max = 40) String phone,
			@Size(max = 1000) String staffNote) {

		Pattern pattern() {
			return new Pattern(spaceId, date, untilDate, start, durationMin);
		}

	}

	record CancelFromRequest(@NotNull UUID fromReservationId, @NotBlank @Size(max = 500) String reason,
			Boolean waiveFee) {
	}

	record MoveFromRequest(@NotNull UUID fromReservationId, UUID spaceId, @NotNull LocalTime start,
			@Min(5) @Max(1440) Integer durationMin, Boolean consent, @Size(max = 500) String reason) {
	}

}
