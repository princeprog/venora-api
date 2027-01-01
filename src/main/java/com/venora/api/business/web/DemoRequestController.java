package com.venora.api.business.web;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.venora.api.business.application.DemoRequestService;
import com.venora.api.business.application.DemoRequestService.DemoRequestView;
import com.venora.api.shared.ratelimit.RateLimiter;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Tag(name = "Demo requests")
@RestController
class DemoRequestController {

	private final DemoRequestService requests;

	private final RateLimiter limiter;

	DemoRequestController(DemoRequestService requests, RateLimiter limiter) {
		this.requests = requests;
		this.limiter = limiter;
	}

	/** Public form. Creates a lead for the platform team; it grants no access. */
	@PostMapping("/api/v1/demo-requests")
	@ResponseStatus(HttpStatus.CREATED)
	Submitted submit(@Valid @RequestBody SubmitRequest request, HttpServletRequest http) {
		limiter.check("demo:" + http.getRemoteAddr(), 5, Duration.ofHours(1));
		DemoRequestView saved = requests.submit(request.venueName(), request.contactName(), request.email(),
				request.phone(), request.note());
		return new Submitted(saved.id());
	}

	@GetMapping("/api/v1/admin/demo-requests")
	List<DemoRequestView> list(@RequestParam(defaultValue = "false") boolean includeClosed) {
		return requests.list(includeClosed);
	}

	@PostMapping("/api/v1/admin/demo-requests/{id}/contacted")
	DemoRequestView contacted(@PathVariable UUID id) {
		return requests.markContacted(id);
	}

	@PostMapping("/api/v1/admin/demo-requests/{id}/decline")
	DemoRequestView decline(@PathVariable UUID id, @Valid @RequestBody DeclineRequest request) {
		return requests.decline(id, request.reason());
	}

	record SubmitRequest(@NotBlank @Size(max = 120) String venueName, @NotBlank @Size(max = 120) String contactName,
			@NotBlank @Email @Size(max = 254) String email, @Size(max = 40) String phone, @Size(max = 2000) String note) {
	}

	record Submitted(UUID id) {
	}

	record DeclineRequest(@NotBlank @Size(max = 500) String reason) {
	}

}
