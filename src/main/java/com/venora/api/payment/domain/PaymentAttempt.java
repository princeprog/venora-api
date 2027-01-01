package com.venora.api.payment.domain;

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

/** Money someone says was paid. It counts toward nothing until staff approve it, which posts exactly one payment. */
@Entity
@Table(schema = "payment", name = "payment_attempts")
public class PaymentAttempt extends BaseEntity {

	public enum State {

		SUBMITTED, APPROVED, REJECTED;

		@EnumeratedValue
		private final String value = name().toLowerCase();

		public String value() {
			return value;
		}

	}

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID branchId;

	@Column(nullable = false, updatable = false)
	private UUID reservationId;

	@Column(updatable = false)
	private UUID payerId;

	private UUID reviewerId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, updatable = false)
	private PaymentMethod method;

	@Column(updatable = false)
	private String reference;

	@Column(nullable = false, updatable = false)
	private long amount;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private State state = State.SUBMITTED;

	@Column(nullable = false, updatable = false)
	private boolean late;

	@Column(nullable = false, updatable = false)
	private Instant submittedAt;

	private Instant reviewedAt;

	private String reason;

	protected PaymentAttempt() {
	}

	public PaymentAttempt(UUID businessId, UUID branchId, UUID reservationId, UUID payerId, PaymentMethod method,
			String reference, long amount, boolean late, Instant submittedAt) {
		this.businessId = businessId;
		this.branchId = branchId;
		this.reservationId = reservationId;
		this.payerId = payerId;
		this.method = method;
		this.reference = reference;
		this.amount = amount;
		this.late = late;
		this.submittedAt = submittedAt;
	}

	public void approve(UUID reviewerMemberId, Instant at) {
		requireSubmitted();
		state = State.APPROVED;
		reviewerId = reviewerMemberId;
		reviewedAt = at;
	}

	public void reject(UUID reviewerMemberId, Instant at, String reason) {
		requireSubmitted();
		state = State.REJECTED;
		reviewerId = reviewerMemberId;
		reviewedAt = at;
		this.reason = reason;
	}

	private void requireSubmitted() {
		if (state != State.SUBMITTED) {
			throw ApiException.conflict("attempt_reviewed", "This payment was already " + state.value() + ".");
		}
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getBranchId() {
		return branchId;
	}

	public UUID getReservationId() {
		return reservationId;
	}

	public UUID getPayerId() {
		return payerId;
	}

	public UUID getReviewerId() {
		return reviewerId;
	}

	public PaymentMethod getMethod() {
		return method;
	}

	public String getReference() {
		return reference;
	}

	public long getAmount() {
		return amount;
	}

	public State getState() {
		return state;
	}

	public boolean isLate() {
		return late;
	}

	public Instant getSubmittedAt() {
		return submittedAt;
	}

	public Instant getReviewedAt() {
		return reviewedAt;
	}

	public String getReason() {
		return reason;
	}

}
