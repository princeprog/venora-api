package com.venora.api.play.domain;

import java.time.Instant;
import java.util.UUID;

import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/**
 * One player's part of a booking's price. A venue share is paid to the venue with a proof the staff verify; an
 * organizer share is paid to the organizer and never touches the venue's balance. Each share has its own private
 * link; only its digest is stored.
 */
@Entity
@Table(schema = "play", name = "split_shares")
public class SplitShare extends BaseEntity {

	public enum Recipient {

		VENUE, ORGANIZER;

		@EnumeratedValue
		private final String value = name().toLowerCase();

		public String value() {
			return value;
		}

		public static Recipient of(String text) {
			for (Recipient r : values()) {
				if (r.value.equals(text)) {
					return r;
				}
			}
			return null;
		}

	}

	public enum State {

		OPEN, PAID, CANCELED;

		@EnumeratedValue
		private final String value = name().toLowerCase();

		public String value() {
			return value;
		}

	}

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID reservationId;

	@Column(updatable = false)
	private UUID participantId;

	@Column(updatable = false)
	private UUID customerId;

	@Column(nullable = false, updatable = false)
	private String label;

	@Column(nullable = false, updatable = false)
	private long amountDue;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, updatable = false)
	private Recipient recipient;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private State state = State.OPEN;

	@Column(nullable = false)
	private String tokenDigest;

	@Column(nullable = false)
	private Instant expiresAt;

	protected SplitShare() {
	}

	public SplitShare(UUID businessId, UUID reservationId, String label, long amountDue, Recipient recipient,
			String tokenDigest, Instant expiresAt) {
		this.businessId = businessId;
		this.reservationId = reservationId;
		this.label = label;
		this.amountDue = amountDue;
		this.recipient = recipient;
		this.tokenDigest = tokenDigest;
		this.expiresAt = expiresAt;
	}

	/** A Play player's share of a game's price, paid from the game page rather than a link. */
	public static SplitShare forParticipant(UUID businessId, UUID reservationId, UUID participantId, String label,
			long amountDue, Recipient recipient, String tokenDigest, Instant expiresAt) {
		SplitShare share = new SplitShare(businessId, reservationId, label, amountDue, recipient, tokenDigest,
				expiresAt);
		share.participantId = participantId;
		return share;
	}

	public void paid() {
		if (state == State.OPEN) {
			state = State.PAID;
		}
	}

	public void cancel() {
		if (state == State.PAID) {
			throw ApiException.conflict("share_paid", "This share is already paid.");
		}
		state = State.CANCELED;
	}

	public void newLink(String digest) {
		if (state != State.OPEN) {
			throw ApiException.conflict("share_closed", "Only an open share gets a new link.");
		}
		this.tokenDigest = digest;
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getReservationId() {
		return reservationId;
	}

	public UUID getParticipantId() {
		return participantId;
	}

	public String getLabel() {
		return label;
	}

	public long getAmountDue() {
		return amountDue;
	}

	public Recipient getRecipient() {
		return recipient;
	}

	public State getState() {
		return state;
	}

	public Instant getExpiresAt() {
		return expiresAt;
	}

}
