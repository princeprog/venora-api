package com.venora.api.booking.web;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.venora.api.booking.application.CalendarService;
import com.venora.api.booking.application.CalendarService.CalendarDay;
import com.venora.api.booking.application.CalendarService.FrontDesk;

import io.swagger.v3.oas.annotations.tags.Tag;

/** The branch calendar, the front desk work list, and the live update stream. */
@Tag(name = "Calendar")
@RestController
@RequestMapping("/api/v1/businesses/{businessId}")
class CalendarController {

	private final CalendarService calendar;

	private final CalendarStream stream;

	CalendarController(CalendarService calendar, CalendarStream stream) {
		this.calendar = calendar;
		this.stream = stream;
	}

	/** One day for every space in the branch. {@code date} defaults to today in the branch time zone. */
	@GetMapping("/calendar")
	CalendarDay day(@PathVariable UUID businessId, @RequestParam UUID branchId,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
		return calendar.day(businessId, branchId, date);
	}

	@GetMapping("/front-desk")
	FrontDesk frontDesk(@PathVariable UUID businessId, @RequestParam UUID branchId) {
		return calendar.frontDesk(businessId, branchId);
	}

	/**
	 * Server-Sent Events: {@code calendar} events name what changed; refetch after any reconnect. {@code no-transform}
	 * and {@code X-Accel-Buffering} keep the web app's proxy and any reverse proxy from compressing or buffering the
	 * stream, which would hold events back.
	 */
	@GetMapping(path = "/calendar/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
	ResponseEntity<SseEmitter> stream(@PathVariable UUID businessId, @RequestParam UUID branchId) {
		calendar.requireView(businessId, branchId);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noCache().noTransform())
			.header("X-Accel-Buffering", "no")
			.body(stream.subscribe(businessId, branchId));
	}

}
