package com.venora.api.messaging.domain;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.Immutable;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** One try at sending a notification. Append-only. */
@Entity
@Immutable
@Table(schema = "messaging", name = "delivery_attempts")
public class DeliveryAttempt extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID notificationId;

	@Column(nullable = false, updatable = false)
	private int attemptNo;

	@Column(updatable = false)
	private String providerRef;

	@Column(updatable = false)
	private Instant sentAt;

	@Column(updatable = false)
	private String error;

	@Column(nullable = false, updatable = false)
	private String state;

	protected DeliveryAttempt() {
	}

	private DeliveryAttempt(Notification n, int attemptNo, String providerRef, Instant sentAt, String error,
			String state) {
		this.businessId = n.getBusinessId();
		this.notificationId = n.getId();
		this.attemptNo = attemptNo;
		this.providerRef = providerRef;
		this.sentAt = sentAt;
		this.error = error;
		this.state = state;
	}

	public static DeliveryAttempt sent(Notification n, int attemptNo, String providerRef, Instant at) {
		return new DeliveryAttempt(n, attemptNo, providerRef, at, null, "sent");
	}

	public static DeliveryAttempt failed(Notification n, int attemptNo, String error) {
		return new DeliveryAttempt(n, attemptNo, null, null, error, "failed");
	}

	public UUID getNotificationId() {
		return notificationId;
	}

	public int getAttemptNo() {
		return attemptNo;
	}

	public String getError() {
		return error;
	}

	public String getState() {
		return state;
	}

}
