package com.venora.api.booking.domain;

import java.time.Instant;
import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * One resource reserved for a half-open time range, including any setup buffer, by exactly one reservation, live
 * waiting-list offer or closure. PostgreSQL rejects two active blocking allocations of the same resource that overlap.
 */
@Entity
@Table(schema = "booking", name = "allocations")
public class Allocation extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID resourceId;

	@Column(updatable = false)
	private UUID reservationId;

	@Column(updatable = false)
	private UUID blockId;

	@Column(updatable = false)
	private UUID offerId;

	@Column(nullable = false)
	private Instant startsAt;

	@Column(nullable = false)
	private Instant endsAt;

	private Instant expiresAt;

	@Column(nullable = false)
	private boolean blocking = true;

	private Instant releasedAt;

	protected Allocation() {
	}

	private Allocation(UUID businessId, UUID resourceId, UUID reservationId, UUID blockId, UUID offerId,
			Instant startsAt, Instant endsAt, Instant expiresAt) {
		this.businessId = businessId;
		this.resourceId = resourceId;
		this.reservationId = reservationId;
		this.blockId = blockId;
		this.offerId = offerId;
		this.startsAt = startsAt;
		this.endsAt = endsAt;
		this.expiresAt = expiresAt;
	}

	public static Allocation forReservation(Reservation r, UUID resourceId, Instant startsAt, Instant endsAt) {
		return new Allocation(r.getBusinessId(), resourceId, r.getId(), null, null, startsAt, endsAt,
				r.getHoldUntil());
	}

	public static Allocation forBlock(BlockedSchedule b, UUID resourceId) {
		return new Allocation(b.getBusinessId(), resourceId, null, b.getId(), null, b.getStartsAt(), b.getEndsAt(),
				null);
	}

	/** A live waiting-list offer holds the time for one guest until it is accepted, declined or expires. */
	public static Allocation forOffer(WaitlistOffer o, UUID resourceId, Instant startsAt, Instant endsAt) {
		return new Allocation(o.getBusinessId(), resourceId, null, null, o.getId(), startsAt, endsAt,
				o.getExpiresAt());
	}

	public void release(Instant at) {
		if (releasedAt == null) {
			releasedAt = at;
		}
	}

	public UUID getResourceId() {
		return resourceId;
	}

	public UUID getReservationId() {
		return reservationId;
	}

	public UUID getBlockId() {
		return blockId;
	}

	public UUID getOfferId() {
		return offerId;
	}

	public Instant getStartsAt() {
		return startsAt;
	}

	public Instant getEndsAt() {
		return endsAt;
	}

	public Instant getReleasedAt() {
		return releasedAt;
	}

}
