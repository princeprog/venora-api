package com.venora.api.billing.domain;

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

/** A transfer the owner says they sent Venora. Counts only after the platform team verifies it. */
@Entity
@Table(schema = "billing", name = "subscription_payments")
public class SubscriptionPayment extends BaseEntity {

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
	private UUID invoiceId;

	@Column(updatable = false)
	private UUID submittedBy;

	private UUID verifiedBy;

	@Column(nullable = false, updatable = false)
	private String method;

	@Column(nullable = false, updatable = false)
	private String reference;

	@Column(nullable = false, updatable = false)
	private long amount;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private State state = State.SUBMITTED;

	@Column(nullable = false, updatable = false)
	private Instant submittedAt;

	private Instant reviewedAt;

	private Long receiptSeq;

	private String receiptNo;

	private String reason;

	protected SubscriptionPayment() {
	}

	public SubscriptionPayment(SubscriptionInvoice invoice, UUID submittedBy, String method, String reference,
			long amount, Instant submittedAt) {
		this.businessId = invoice.getBusinessId();
		this.invoiceId = invoice.getId();
		this.submittedBy = submittedBy;
		this.method = method;
		this.reference = reference;
		this.amount = amount;
		this.submittedAt = submittedAt;
	}

	public void approve(UUID adminId, long receiptSeq, Instant at) {
		requireSubmitted();
		state = State.APPROVED;
		verifiedBy = adminId;
		reviewedAt = at;
		this.receiptSeq = receiptSeq;
		this.receiptNo = "VR-%06d".formatted(receiptSeq);
	}

	public void reject(UUID adminId, String reason, Instant at) {
		requireSubmitted();
		state = State.REJECTED;
		verifiedBy = adminId;
		reviewedAt = at;
		this.reason = reason;
	}

	private void requireSubmitted() {
		if (state != State.SUBMITTED) {
			throw ApiException.conflict("payment_reviewed", "This payment was already " + state.value() + ".");
		}
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getInvoiceId() {
		return invoiceId;
	}

	public UUID getSubmittedBy() {
		return submittedBy;
	}

	public UUID getVerifiedBy() {
		return verifiedBy;
	}

	public String getMethod() {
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

	public Instant getSubmittedAt() {
		return submittedAt;
	}

	public Instant getReviewedAt() {
		return reviewedAt;
	}

	public String getReceiptNo() {
		return receiptNo;
	}

	public String getReason() {
		return reason;
	}

}
