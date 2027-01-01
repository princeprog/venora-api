package com.venora.api.payment.domain;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.Immutable;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/** Verified money received for a booking, with its receipt number. Never edited; mistakes are refunded. */
@Entity
@Immutable
@Table(schema = "payment", name = "payments")
public class Payment extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID branchId;

	@Column(nullable = false, updatable = false)
	private UUID attemptId;

	@Column(nullable = false, updatable = false)
	private UUID reservationId;

	@Column(updatable = false)
	private UUID shiftId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, updatable = false)
	private PaymentMethod method;

	@Column(nullable = false, updatable = false)
	private long amount;

	@Column(nullable = false, updatable = false)
	private String currency = "PHP";

	@Column(nullable = false, updatable = false)
	private Instant receivedAt;

	@Column(nullable = false, updatable = false)
	private long receiptSeq;

	@Column(nullable = false, updatable = false)
	private String receiptNo;

	protected Payment() {
	}

	public Payment(PaymentAttempt attempt, UUID shiftId, Instant receivedAt, long receiptSeq) {
		this.businessId = attempt.getBusinessId();
		this.branchId = attempt.getBranchId();
		this.attemptId = attempt.getId();
		this.reservationId = attempt.getReservationId();
		this.shiftId = shiftId;
		this.method = attempt.getMethod();
		this.amount = attempt.getAmount();
		this.receivedAt = receivedAt;
		this.receiptSeq = receiptSeq;
		this.receiptNo = "OR-%06d".formatted(receiptSeq);
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getBranchId() {
		return branchId;
	}

	public UUID getAttemptId() {
		return attemptId;
	}

	public UUID getReservationId() {
		return reservationId;
	}

	public UUID getShiftId() {
		return shiftId;
	}

	public PaymentMethod getMethod() {
		return method;
	}

	public long getAmount() {
		return amount;
	}

	public String getCurrency() {
		return currency;
	}

	public Instant getReceivedAt() {
		return receivedAt;
	}

	public long getReceiptSeq() {
		return receiptSeq;
	}

	public String getReceiptNo() {
		return receiptNo;
	}

}
