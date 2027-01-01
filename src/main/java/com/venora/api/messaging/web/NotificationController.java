package com.venora.api.messaging.web;

import java.util.List;
import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.venora.api.messaging.application.NotificationQueries;
import com.venora.api.messaging.application.NotificationQueries.NotificationView;

import io.swagger.v3.oas.annotations.tags.Tag;

/** Sent and pending messages. While messages are log-only, this is where staff and the platform team read them. */
@Tag(name = "Notifications")
@RestController
@RequestMapping("/api/v1")
class NotificationController {

	private final NotificationQueries queries;

	NotificationController(NotificationQueries queries) {
		this.queries = queries;
	}

	@GetMapping("/admin/notifications")
	List<NotificationView> admin(@RequestParam(required = false) UUID businessId,
			@RequestParam(required = false) String state, @RequestParam(defaultValue = "50") int limit) {
		return queries.forAdmin(businessId, state, limit);
	}

	@GetMapping("/businesses/{businessId}/notifications")
	List<NotificationView> business(@PathVariable UUID businessId, @RequestParam(required = false) String state,
			@RequestParam(defaultValue = "50") int limit) {
		return queries.forBusiness(businessId, state, limit);
	}

}
