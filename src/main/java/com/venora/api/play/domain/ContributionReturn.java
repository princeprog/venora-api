package com.venora.api.play.domain;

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

/**
 * Money a player asks back, up to what they contributed, from whoever received it. The organizer returns what was
 * paid to them; a venue contribution goes back only through a venue refund of its payment, matched here.
 */
@Entity
@Table(schema = "play", name = "contribution_returns")
public class ContributionReturn extends BaseEntity {

	public enum Status {

		REQUESTED, REFUNDING, COMPLETED, DECLINED;

		@EnumeratedValue
		private final String value = name().toLowerCase();

		public String value() {
			return value;
		}

	}

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID contributionId;

	private UUID refundId;

	@Column(nullable = false)
	private long amount;

	@Column(nullable = false, updatable = false)
	private String reason;

	private String recipientRef;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private Status status = Status.REQUESTED;

	private String decisionNote;

	@Column(updatable = false)
	private UUID requestedBy;

	private Instant processedAt;

	protected ContributionReturn() {
	}

	public ContributionReturn(UUID businessId, UUID contributionId, long amount, String reason, UUID requestedBy) {
		this.businessId = businessId;
		this.contributionId = contributionId;
		this.amount = amount;
		this.reason = reason;
		this.requestedBy = requestedBy;
	}

	/** Matched to a venue refund of the contribution's payment; it completes with that refund. */
	public void refunding(UUID refundId, long amount) {
		requireRequested();
		this.refundId = refundId;
		this.amount = amount;
		this.status = Status.REFUNDING;
	}

	public void completed(String reference, Instant now) {
		if (status != Status.REQUESTED && status != Status.REFUNDING) {
			throw ApiException.conflict("return_closed", "This return is already " + status.value() + ".");
		}
		status = Status.COMPLETED;
		recipientRef = reference;
		processedAt = now;
	}

	public void declined(String note, Instant now) {
		requireRequested();
		status = Status.DECLINED;
		decisionNote = note;
		processedAt = now;
	}

	/** The venue rejected the refund this return waited on. */
	public void refundRejected(String note, Instant now) {
		if (status == Status.REFUNDING) {
			status = Status.DECLINED;
			decisionNote = note;
			processedAt = now;
		}
	}

	/** The refund's transfer failed: the money is still owed, so the return waits for a new refund. */
	public void refundFailed() {
		if (status == Status.REFUNDING) {
			status = Status.REQUESTED;
			refundId = null;
		}
	}

	private void requireRequested() {
		if (status != Status.REQUESTED) {
			throw ApiException.conflict("return_closed", "This return is already " + status.value() + ".");
		}
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getContributionId() {
		return contributionId;
	}

	public UUID getRefundId() {
		return refundId;
	}

	public long getAmount() {
		return amount;
	}

	public String getReason() {
		return reason;
	}

	public String getRecipientRef() {
		return recipientRef;
	}

	public Status getStatus() {
		return status;
	}

	public String getDecisionNote() {
		return decisionNote;
	}

	public Instant getProcessedAt() {
		return processedAt;
	}

}
