package com.venora.api.booking.domain;

import java.time.Instant;
import java.util.UUID;

import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/** One exclusive offer of an opened time to one waiting guest, answered once. */
@Entity
@Table(schema = "booking", name = "waitlist_offers")
public class WaitlistOffer extends BaseEntity {

	public enum State {

		OFFERED, ACCEPTED, DECLINED, EXPIRED, WITHDRAWN;

		@EnumeratedValue
		private final String value = name().toLowerCase();

		public String value() {
			return value;
		}

	}

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID entryId;

	private UUID reservationId;

	@Column(nullable = false, updatable = false)
	private Instant offeredAt;

	@Column(nullable = false, updatable = false)
	private Instant expiresAt;

	private Instant answeredAt;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private State state = State.OFFERED;

	@Column(nullable = false, updatable = false)
	private String tokenDigest;

	protected WaitlistOffer() {
	}

	public WaitlistOffer(UUID businessId, UUID entryId, Instant offeredAt, Instant expiresAt, String tokenDigest) {
		this.businessId = businessId;
		this.entryId = entryId;
		this.offeredAt = offeredAt;
		this.expiresAt = expiresAt;
		this.tokenDigest = tokenDigest;
	}

	public boolean isLive(Instant now) {
		return state == State.OFFERED && now.isBefore(expiresAt);
	}

	public void accept(UUID reservationId, Instant at) {
		requireOpen();
		this.reservationId = reservationId;
		answer(State.ACCEPTED, at);
	}

	public void decline(Instant at) {
		requireOpen();
		answer(State.DECLINED, at);
	}

	public void expire(Instant at) {
		requireOpen();
		answer(State.EXPIRED, at);
	}

	/** Staff closed the guest's request while the offer was live. */
	public void withdraw(Instant at) {
		requireOpen();
		answer(State.WITHDRAWN, at);
	}

	private void requireOpen() {
		if (state != State.OFFERED) {
			throw ApiException.conflict("offer_closed", "This offer was already " + state.value() + ".");
		}
	}

	private void answer(State to, Instant at) {
		state = to;
		answeredAt = at;
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getEntryId() {
		return entryId;
	}

	public UUID getReservationId() {
		return reservationId;
	}

	public Instant getOfferedAt() {
		return offeredAt;
	}

	public Instant getExpiresAt() {
		return expiresAt;
	}

	public Instant getAnsweredAt() {
		return answeredAt;
	}

	public State getState() {
		return state;
	}

}
