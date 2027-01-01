package com.venora.api.messaging.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.customer.application.Contacts;
import com.venora.api.messaging.domain.Notification;
import com.venora.api.messaging.domain.NotificationRepository;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.security.CurrentUser;

/** Message history for the admin screen and for owners and managers. Destinations are masked. */
@Service
public class NotificationQueries {

	private static final int MAX = 200;

	private final NotificationRepository notifications;

	private final BusinessAccess access;

	NotificationQueries(NotificationRepository notifications, BusinessAccess access) {
		this.notifications = notifications;
		this.access = access;
	}

	@Transactional(readOnly = true)
	public List<NotificationView> forAdmin(UUID businessId, String state, int limit) {
		CurrentUser.requirePlatformAdmin();
		Notification.State s = state(state);
		Limit l = Limit.of(Math.clamp(limit, 1, MAX));
		List<Notification> found;
		if (businessId != null) {
			found = s == null ? notifications.findByBusinessIdOrderByCreatedAtDesc(businessId, l)
					: notifications.findByBusinessIdAndStateOrderByCreatedAtDesc(businessId, s, l);
		}
		else {
			found = s == null ? notifications.findAllByOrderByCreatedAtDesc(l)
					: notifications.findByStateOrderByCreatedAtDesc(s, l);
		}
		return found.stream().map(NotificationQueries::view).toList();
	}

	@Transactional(readOnly = true)
	public List<NotificationView> forBusiness(UUID businessId, String state, int limit) {
		access.require(businessId, Permissions.REPORTS_VIEW);
		Notification.State s = state(state);
		Limit l = Limit.of(Math.clamp(limit, 1, MAX));
		List<Notification> found = s == null ? notifications.findByBusinessIdOrderByCreatedAtDesc(businessId, l)
				: notifications.findByBusinessIdAndStateOrderByCreatedAtDesc(businessId, s, l);
		return found.stream().map(NotificationQueries::view).toList();
	}

	private static Notification.State state(String state) {
		if (state == null || state.isBlank()) {
			return null;
		}
		for (Notification.State s : Notification.State.values()) {
			if (s.value().equals(state)) {
				return s;
			}
		}
		throw ApiException.invalidField("state", "Use pending, sent or failed.");
	}

	private static NotificationView view(Notification n) {
		return new NotificationView(n.getId(), n.getBusinessId(), n.getReservationId(), n.getTemplate(),
				n.getChannel().value(), Contacts.mask(n.getDestination()), n.getSubject(), n.getBody(),
				n.getState().value(), n.getAttempts(), n.getCreatedAt(), n.getSentAt());
	}

	/** {@code body} is the display copy; private links are replaced. */
	public record NotificationView(UUID id, UUID businessId, UUID reservationId, String template, String channel,
			String destination, String subject, String body, String state, int attempts, Instant createdAt,
			Instant sentAt) {
	}

}
