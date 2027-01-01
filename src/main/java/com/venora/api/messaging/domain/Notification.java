package com.venora.api.messaging.domain;

import java.time.Instant;
import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/**
 * One message planned from an outbox event. {@code body} is a display copy with private links removed; the message
 * that goes out is rendered again from the event at send time.
 */
@Entity
@Table(schema = "messaging", name = "notifications")
public class Notification extends BaseEntity {

	public enum Channel {

		EMAIL, SMS;

		@EnumeratedValue
		private final String value = name().toLowerCase();

		public String value() {
			return value;
		}

	}

	public enum State {

		PENDING, SENT, FAILED;

		@EnumeratedValue
		private final String value = name().toLowerCase();

		public String value() {
			return value;
		}

	}

	public static final int MAX_ATTEMPTS = 5;

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID eventId;

	@Column(updatable = false)
	private UUID reservationId;

	@Column(updatable = false)
	private UUID recipientId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, updatable = false)
	private Channel channel;

	@Column(nullable = false, updatable = false)
	private String destination;

	@Column(nullable = false, updatable = false)
	private String template;

	@Column(nullable = false, updatable = false)
	private String subject;

	@Column(nullable = false, updatable = false)
	private String body;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private State state = State.PENDING;

	@Column(nullable = false)
	private int attempts;

	@Column(nullable = false)
	private Instant sendAfter;

	private Instant sentAt;

	protected Notification() {
	}

	public Notification(UUID businessId, UUID eventId, UUID reservationId, UUID recipientId, Channel channel,
			String destination, String template, String subject, String body, Instant sendAfter) {
		this.businessId = businessId;
		this.eventId = eventId;
		this.reservationId = reservationId;
		this.recipientId = recipientId;
		this.channel = channel;
		this.destination = destination;
		this.template = template;
		this.subject = subject;
		this.body = body;
		this.sendAfter = sendAfter;
	}

	public void sent(Instant at) {
		attempts++;
		state = State.SENT;
		sentAt = at;
	}

	/** Backs off 1, 2, 4, 8 minutes, then gives up. */
	public void failed(Instant at) {
		attempts++;
		if (attempts >= MAX_ATTEMPTS) {
			state = State.FAILED;
		}
		else {
			sendAfter = at.plusSeconds(60L << (attempts - 1));
		}
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getEventId() {
		return eventId;
	}

	public UUID getReservationId() {
		return reservationId;
	}

	public UUID getRecipientId() {
		return recipientId;
	}

	public Channel getChannel() {
		return channel;
	}

	public String getDestination() {
		return destination;
	}

	public String getTemplate() {
		return template;
	}

	public String getSubject() {
		return subject;
	}

	public String getBody() {
		return body;
	}

	public State getState() {
		return state;
	}

	public int getAttempts() {
		return attempts;
	}

	public Instant getSendAfter() {
		return sendAfter;
	}

	public Instant getSentAt() {
		return sentAt;
	}

}
