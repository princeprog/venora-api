package com.venora.api.access.domain;

import java.time.Instant;
import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/** The admin verified a transfer request. Ownership changes only when the successor is approved. */
@Entity
@Table(schema = "access", name = "ownership_transfers")
public class OwnershipTransfer extends BaseEntity {

	public enum Outcome {

		PENDING, COMPLETED, CANCELED;

		@EnumeratedValue
		private final String value = name().toLowerCase();

	}

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID invitationId;

	@Column(nullable = false, updatable = false)
	private UUID formerMemberId;

	@Column(nullable = false, updatable = false)
	private UUID verifiedBy;

	@Column(nullable = false, updatable = false)
	private Instant verifiedAt;

	private Instant completedAt;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private Outcome outcome = Outcome.PENDING;

	protected OwnershipTransfer() {
	}

	public OwnershipTransfer(UUID businessId, UUID invitationId, UUID formerMemberId, UUID verifiedBy,
			Instant verifiedAt) {
		this.businessId = businessId;
		this.invitationId = invitationId;
		this.formerMemberId = formerMemberId;
		this.verifiedBy = verifiedBy;
		this.verifiedAt = verifiedAt;
	}

	public void complete(Instant now) {
		outcome = Outcome.COMPLETED;
		completedAt = now;
	}

	public void cancel() {
		outcome = Outcome.CANCELED;
	}

	public UUID getFormerMemberId() {
		return formerMemberId;
	}

	public Outcome getOutcome() {
		return outcome;
	}

}
