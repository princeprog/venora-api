package com.venora.api.booking.domain;

import java.time.Instant;
import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** A guest's private link to one booking. Only the token's digest is stored. */
@Entity
@Table(schema = "booking", name = "booking_links")
public class BookingLink extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID reservationId;

	@Column(updatable = false)
	private UUID checkId;

	@Column(nullable = false, updatable = false)
	private String purpose = "manage";

	@Column(nullable = false, updatable = false)
	private String tokenDigest;

	@Column(nullable = false)
	private Instant expiresAt;

	private Instant revokedAt;

	private Instant usedAt;

	protected BookingLink() {
	}

	public BookingLink(UUID businessId, UUID reservationId, UUID checkId, String tokenDigest, Instant expiresAt) {
		this.businessId = businessId;
		this.reservationId = reservationId;
		this.checkId = checkId;
		this.tokenDigest = tokenDigest;
		this.expiresAt = expiresAt;
	}

	public boolean isUsable(Instant now) {
		return revokedAt == null && now.isBefore(expiresAt);
	}

	public void revoke(Instant at) {
		if (revokedAt == null) {
			revokedAt = at;
		}
	}

	public void markUsed(Instant at) {
		if (usedAt == null) {
			usedAt = at;
		}
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getReservationId() {
		return reservationId;
	}

	public Instant getExpiresAt() {
		return expiresAt;
	}

}
