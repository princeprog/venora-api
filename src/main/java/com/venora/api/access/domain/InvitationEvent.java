package com.venora.api.access.domain;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.Immutable;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/** Append-only history of an invitation. */
@Entity
@Immutable
@Table(schema = "access", name = "invitation_events")
public class InvitationEvent extends BaseEntity {

	public enum Action {

		CREATED, CLAIMED, APPROVED, REJECTED, REPLACED, REVOKED, EXPIRED;

		@EnumeratedValue
		private final String value = name().toLowerCase();

	}

	@Column(nullable = false)
	private UUID businessId;

	@Column(nullable = false)
	private UUID invitationId;

	private UUID actorId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private Action action;

	private String reason;

	@Column(nullable = false)
	private Instant occurredAt;

	protected InvitationEvent() {
	}

	public InvitationEvent(Invitation invitation, UUID actorId, Action action, String reason, Instant occurredAt) {
		this.businessId = invitation.getBusinessId();
		this.invitationId = invitation.getId();
		this.actorId = actorId;
		this.action = action;
		this.reason = reason;
		this.occurredAt = occurredAt;
	}

	public UUID getInvitationId() {
		return invitationId;
	}

	public UUID getActorId() {
		return actorId;
	}

	public Action getAction() {
		return action;
	}

	public String getReason() {
		return reason;
	}

	public Instant getOccurredAt() {
		return occurredAt;
	}

}
