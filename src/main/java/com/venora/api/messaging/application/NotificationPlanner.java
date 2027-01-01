package com.venora.api.messaging.application;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.venora.api.access.application.Permissions;
import com.venora.api.access.application.StaffDirectory;
import com.venora.api.messaging.domain.Notification;
import com.venora.api.messaging.domain.NotificationRepository;
import com.venora.api.platform.application.OutboxHandler;

/**
 * Turns outbox events into notifications: guests hear about their own booking and payments, managers about overdue
 * reviews and shift differences. Redelivered events plan nothing twice.
 */
@Component
class NotificationPlanner implements OutboxHandler {

	private final NotificationRepository notifications;

	private final StaffDirectory staff;

	private final Clock clock;

	NotificationPlanner(NotificationRepository notifications, StaffDirectory staff, Clock clock) {
		this.notifications = notifications;
		this.staff = staff;
		this.clock = clock;
	}

	@Override
	public boolean handles(String topic) {
		return Templates.GUEST.contains(topic) || Templates.MANAGERS.contains(topic) || Templates.OWNERS.contains(topic);
	}

	@Override
	public void handle(Message message) {
		if (message.businessId() == null) {
			return;
		}
		Map<String, Object> p = message.payload();
		if (Templates.GUEST.contains(message.topic())) {
			String email = text(p.get("email"));
			String phone = text(p.get("phone"));
			if (email != null) {
				plan(message, Notification.Channel.EMAIL, email, null);
			}
			else if (phone != null) {
				plan(message, Notification.Channel.SMS, phone, null);
			}
			return;
		}
		if (Templates.OWNERS.contains(message.topic())) {
			staff.withPermission(message.businessId(), null, Permissions.BILLING_MANAGE)
				.forEach(c -> plan(message, Notification.Channel.EMAIL, c.email(), c.userId()));
			return;
		}
		String branch = text(p.get("branchId"));
		staff.withPermission(message.businessId(), branch == null ? null : UUID.fromString(branch),
				Permissions.BOOKINGS_OVERRIDE_POLICY)
			.forEach(c -> plan(message, Notification.Channel.EMAIL, c.email(), c.userId()));
	}

	private void plan(Message message, Notification.Channel channel, String destination, UUID recipientId) {
		if (notifications.existsByEventIdAndTemplateAndDestination(message.id(), message.topic(), destination)) {
			return;
		}
		Map<String, Object> shown = new HashMap<>(message.payload());
		if (shown.containsKey("link")) {
			shown.put("link", Templates.HIDDEN_LINK);
		}
		Templates.Rendered display = Templates.render(message.topic(), shown);
		String reservation = text(message.payload().get("reservationId"));
		notifications.save(new Notification(message.businessId(), message.id(),
				reservation == null ? null : UUID.fromString(reservation), recipientId, channel, destination,
				message.topic(), display.subject(), display.body(), clock.instant()));
	}

	private static String text(Object value) {
		return value == null || value.toString().isBlank() ? null : value.toString();
	}

}
