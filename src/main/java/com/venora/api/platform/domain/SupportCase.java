package com.venora.api.platform.domain;

import java.time.Instant;
import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/** Recorded reason and time limit for the platform team to see one business's records. */
@Entity
@Table(schema = "platform", name = "support_cases")
public class SupportCase extends BaseEntity {

	public enum State {

		OPEN, CLOSED;

		@EnumeratedValue
		private final String value = name().toLowerCase();

	}

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	private UUID assignedAdminId;

	private UUID requesterId;

	@Column(nullable = false)
	private String contact;

	@Column(nullable = false)
	private String purpose;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private State state = State.OPEN;

	private Instant accessUntil;

	private String outcome;

	private Instant closedAt;

	protected SupportCase() {
	}

	public SupportCase(UUID businessId, UUID assignedAdminId, UUID requesterId, String contact, String purpose,
			Instant accessUntil) {
		this.businessId = businessId;
		this.assignedAdminId = assignedAdminId;
		this.requesterId = requesterId;
		this.contact = contact.strip();
		this.purpose = purpose.strip();
		this.accessUntil = accessUntil;
	}

	public boolean grantsAccess(Instant now) {
		return state == State.OPEN && accessUntil != null && now.isBefore(accessUntil);
	}

	public void close(String outcome, Instant now) {
		state = State.CLOSED;
		this.outcome = outcome;
		closedAt = now;
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getAssignedAdminId() {
		return assignedAdminId;
	}

	public String getContact() {
		return contact;
	}

	public String getPurpose() {
		return purpose;
	}

	public State getState() {
		return state;
	}

	public Instant getAccessUntil() {
		return accessUntil;
	}

	public String getOutcome() {
		return outcome;
	}

	public Instant getClosedAt() {
		return closedAt;
	}

}
