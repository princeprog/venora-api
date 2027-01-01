package com.venora.api.customer.domain;

import java.time.Instant;
import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Table;

/**
 * One booking's use of a voucher. Held at checkout, used once the booking is confirmed, released when the hold
 * expires or the booking is canceled before it was confirmed. Held and used count toward the voucher's limits.
 */
@Entity
@Table(schema = "customer", name = "voucher_redemptions")
public class VoucherRedemption extends BaseEntity {

	public enum State {

		HELD, USED, RELEASED;

		@EnumeratedValue
		private final String value = name().toLowerCase();

		public String value() {
			return value;
		}

	}

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID voucherId;

	@Column(nullable = false, updatable = false)
	private UUID customerId;

	@Column(nullable = false, updatable = false)
	private UUID reservationId;

	@Column(nullable = false, updatable = false)
	private long discount;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private State state = State.HELD;

	private Instant usedAt;

	private Instant releasedAt;

	protected VoucherRedemption() {
	}

	public VoucherRedemption(UUID businessId, UUID voucherId, UUID customerId, UUID reservationId, long discount) {
		this.businessId = businessId;
		this.voucherId = voucherId;
		this.customerId = customerId;
		this.reservationId = reservationId;
		this.discount = discount;
	}

	public void use(Instant at) {
		if (state == State.HELD) {
			state = State.USED;
			usedAt = at;
		}
	}

	/** Only an unused redemption goes back; a used one stays part of the voucher's history. */
	public void release(Instant at) {
		if (state == State.HELD) {
			state = State.RELEASED;
			releasedAt = at;
		}
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getVoucherId() {
		return voucherId;
	}

	public UUID getCustomerId() {
		return customerId;
	}

	public UUID getReservationId() {
		return reservationId;
	}

	public long getDiscount() {
		return discount;
	}

	public State getState() {
		return state;
	}

	public Instant getUsedAt() {
		return usedAt;
	}

	public Instant getReleasedAt() {
		return releasedAt;
	}

}
