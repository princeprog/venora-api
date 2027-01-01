package com.venora.api.booking.domain;

import java.time.Instant;
import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** The one arrival of a booking, and when the session closed. */
@Entity
@Table(schema = "booking", name = "check_ins")
public class CheckIn extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID reservationId;

	@Column(nullable = false, updatable = false)
	private UUID memberId;

	@Column(nullable = false, updatable = false)
	private Instant inAt;

	private Instant outAt;

	@Column(nullable = false, updatable = false)
	private String method;

	protected CheckIn() {
	}

	public CheckIn(UUID businessId, UUID reservationId, UUID memberId, Instant inAt, String method) {
		this.businessId = businessId;
		this.reservationId = reservationId;
		this.memberId = memberId;
		this.inAt = inAt;
		this.method = method;
	}

	public void checkOut(Instant at) {
		if (outAt == null) {
			outAt = at;
		}
	}

	public UUID getReservationId() {
		return reservationId;
	}

	public UUID getMemberId() {
		return memberId;
	}

	public Instant getInAt() {
		return inAt;
	}

	public Instant getOutAt() {
		return outAt;
	}

	public String getMethod() {
		return method;
	}

}
