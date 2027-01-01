package com.venora.api.booking.domain;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.Immutable;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** One state change of a booking. Append-only. */
@Entity
@Immutable
@Table(schema = "booking", name = "reservation_events")
public class ReservationEvent extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID reservationId;

	private UUID actorId;

	private String oldState;

	@Column(nullable = false)
	private String newState;

	@Column(nullable = false)
	private Instant eventTime;

	@Column(nullable = false)
	private String source;

	private String reason;

	protected ReservationEvent() {
	}

	public ReservationEvent(Reservation reservation, String oldState, UUID actorId, String source, String reason,
			Instant at) {
		this.businessId = reservation.getBusinessId();
		this.reservationId = reservation.getId();
		this.oldState = oldState;
		this.newState = reservation.getState().value();
		this.actorId = actorId;
		this.source = source;
		this.reason = reason;
		this.eventTime = at;
	}

	public UUID getReservationId() {
		return reservationId;
	}

	public UUID getActorId() {
		return actorId;
	}

	public String getOldState() {
		return oldState;
	}

	public String getNewState() {
		return newState;
	}

	public Instant getEventTime() {
		return eventTime;
	}

	public String getSource() {
		return source;
	}

	public String getReason() {
		return reason;
	}

}
