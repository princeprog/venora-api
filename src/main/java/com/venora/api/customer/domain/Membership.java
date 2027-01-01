package com.venora.api.customer.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Table;

/** A guest's sports membership: a discount on court rental while it is valid on the service date. */
@Entity
@Table(schema = "customer", name = "memberships")
public class Membership extends BaseEntity {

	public enum State {

		ACTIVE, CANCELED;

		@EnumeratedValue
		private final String value = name().toLowerCase();

		public String value() {
			return value;
		}

	}

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID customerId;

	@Column(nullable = false)
	private String name;

	@Column(nullable = false)
	private LocalDate validFrom;

	private LocalDate validTo;

	@Column(nullable = false)
	private int discountBps;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private State state = State.ACTIVE;

	private Instant canceledAt;

	private String cancelReason;

	@Column(updatable = false)
	private UUID createdBy;

	protected Membership() {
	}

	public Membership(UUID businessId, UUID customerId, String name, LocalDate validFrom, LocalDate validTo,
			int discountBps, UUID createdBy) {
		this.businessId = businessId;
		this.customerId = customerId;
		this.name = name;
		this.validFrom = validFrom;
		this.validTo = validTo;
		this.discountBps = discountBps;
		this.createdBy = createdBy;
	}

	/** Valid on the service date: active, started, and not yet ended (the end date is included). */
	public boolean validOn(LocalDate date) {
		return state == State.ACTIVE && !date.isBefore(validFrom) && (validTo == null || !date.isAfter(validTo));
	}

	public void cancel(String reason, Instant at) {
		if (state == State.CANCELED) {
			throw ApiException.conflict("already_canceled", "This membership is already canceled.");
		}
		state = State.CANCELED;
		canceledAt = at;
		cancelReason = reason;
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getCustomerId() {
		return customerId;
	}

	public String getName() {
		return name;
	}

	public LocalDate getValidFrom() {
		return validFrom;
	}

	public LocalDate getValidTo() {
		return validTo;
	}

	public int getDiscountBps() {
		return discountBps;
	}

	public State getState() {
		return state;
	}

	public Instant getCanceledAt() {
		return canceledAt;
	}

	public String getCancelReason() {
		return cancelReason;
	}

}
