package com.venora.api.payment.domain;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/**
 * Money owed back to the payer of one payment. A manager or owner approves it, then staff record the transfer. A
 * failed refund stays owed and never reduces collections.
 */
@Entity
@Table(schema = "payment", name = "refunds")
public class Refund extends BaseEntity {

	public enum State {

		PENDING, APPROVED, COMPLETED, FAILED, REJECTED;

		@EnumeratedValue
		private final String value = name().toLowerCase();

		/** States that count against the payment's refundable amount. */
		public static final Set<State> ACTIVE = EnumSet.of(PENDING, APPROVED, COMPLETED);

		public String value() {
			return value;
		}

	}

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID branchId;

	@Column(nullable = false, updatable = false)
	private UUID paymentId;

	@Column(nullable = false, updatable = false)
	private UUID reservationId;

	@Column(updatable = false)
	private UUID requestedBy;

	private UUID approverId;

	private UUID shiftId;

	@Column(nullable = false, updatable = false)
	private long amount;

	@Column(nullable = false, updatable = false)
	private String recipientRef;

	@Column(nullable = false, updatable = false)
	private String reason;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private State state = State.PENDING;

	private String reference;

	private String decisionNote;

	@Column(nullable = false, updatable = false)
	private Instant requestedAt;

	private Instant approvedAt;

	private Instant processedAt;

	protected Refund() {
	}

	public Refund(Payment payment, UUID requestedBy, long amount, String recipientRef, String reason,
			Instant requestedAt) {
		this.businessId = payment.getBusinessId();
		this.branchId = payment.getBranchId();
		this.paymentId = payment.getId();
		this.reservationId = payment.getReservationId();
		this.requestedBy = requestedBy;
		this.amount = amount;
		this.recipientRef = recipientRef;
		this.reason = reason;
		this.requestedAt = requestedAt;
	}

	public void approve(UUID approverMemberId, Instant at, String note) {
		require(EnumSet.of(State.PENDING), "approved");
		state = State.APPROVED;
		approverId = approverMemberId;
		approvedAt = at;
		decisionNote = note;
	}

	public void reject(UUID approverMemberId, Instant at, String note) {
		require(EnumSet.of(State.PENDING), "rejected");
		state = State.REJECTED;
		approverId = approverMemberId;
		approvedAt = at;
		decisionNote = note;
	}

	public void complete(String reference, UUID shiftId, Instant at) {
		require(EnumSet.of(State.APPROVED), "completed");
		state = State.COMPLETED;
		this.reference = reference;
		this.shiftId = shiftId;
		processedAt = at;
	}

	public void fail(String note, Instant at) {
		require(EnumSet.of(State.APPROVED), "marked as failed");
		state = State.FAILED;
		decisionNote = note;
		processedAt = at;
	}

	private void require(Set<State> allowed, String action) {
		if (!allowed.contains(state)) {
			throw ApiException.conflict("invalid_state", "A " + state.value() + " refund cannot be " + action + ".");
		}
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getBranchId() {
		return branchId;
	}

	public UUID getPaymentId() {
		return paymentId;
	}

	public UUID getReservationId() {
		return reservationId;
	}

	public UUID getRequestedBy() {
		return requestedBy;
	}

	public UUID getApproverId() {
		return approverId;
	}

	public UUID getShiftId() {
		return shiftId;
	}

	public long getAmount() {
		return amount;
	}

	public String getRecipientRef() {
		return recipientRef;
	}

	public String getReason() {
		return reason;
	}

	public State getState() {
		return state;
	}

	public String getReference() {
		return reference;
	}

	public String getDecisionNote() {
		return decisionNote;
	}

	public Instant getRequestedAt() {
		return requestedAt;
	}

	public Instant getApprovedAt() {
		return approvedAt;
	}

	public Instant getProcessedAt() {
		return processedAt;
	}

}
