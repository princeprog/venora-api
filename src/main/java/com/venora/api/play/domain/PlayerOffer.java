package com.venora.api.play.domain;

import java.time.Instant;
import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/** A place offered to the first player in a game's queue, theirs until they answer or it runs out. */
@Entity
@Table(schema = "play", name = "player_offers")
public class PlayerOffer extends BaseEntity {

	public enum State {

		LIVE, ACCEPTED, DECLINED, EXPIRED, WITHDRAWN;

		@EnumeratedValue
		private final String value = name().toLowerCase();

		public String value() {
			return value;
		}

	}

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID participantId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private State state = State.LIVE;

	@Column(nullable = false, updatable = false)
	private Instant sentAt;

	@Column(nullable = false, updatable = false)
	private Instant expiresAt;

	private Instant answeredAt;

	protected PlayerOffer() {
	}

	public PlayerOffer(UUID businessId, UUID participantId, Instant sentAt, Instant expiresAt) {
		this.businessId = businessId;
		this.participantId = participantId;
		this.sentAt = sentAt;
		this.expiresAt = expiresAt;
	}

	public void answer(State outcome, Instant now) {
		state = outcome;
		answeredAt = now;
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getParticipantId() {
		return participantId;
	}

	public State getState() {
		return state;
	}

	public Instant getSentAt() {
		return sentAt;
	}

	public Instant getExpiresAt() {
		return expiresAt;
	}

}
