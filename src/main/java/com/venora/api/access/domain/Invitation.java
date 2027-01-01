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

/**
 * A copied link for one person. Accepting only claims it and asks for approval; access starts when the inviter's side
 * approves. The database check constraints mirror the transitions below.
 */
@Entity
@Table(schema = "access", name = "invitations")
public class Invitation extends BaseEntity {

	public enum Purpose {

		FIRST_OWNER, OWNERSHIP_TRANSFER, STAFF;

		@EnumeratedValue
		private final String value = name().toLowerCase();

		public boolean isOwner() {
			return this != STAFF;
		}

	}

	public enum Status {

		PENDING, AWAITING_APPROVAL, ACCEPTED, EXPIRED, REVOKED;

		@EnumeratedValue
		private final String value = name().toLowerCase();

		public boolean isOpen() {
			return this == PENDING || this == AWAITING_APPROVAL;
		}

	}

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID roleId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, updatable = false)
	private Purpose purpose;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private Status status = Status.PENDING;

	@Column(nullable = false, updatable = false)
	private String inviteeName;

	@Column(updatable = false)
	private String email;

	@Column(nullable = false, updatable = false)
	private String tokenDigest;

	@Column(nullable = false, updatable = false)
	private UUID sentBy;

	@Column(nullable = false, updatable = false)
	private Instant sentAt;

	@Column(nullable = false, updatable = false)
	private Instant expiresAt;

	private UUID claimedBy;

	private Instant claimedAt;

	private UUID decidedBy;

	private Instant decidedAt;

	private UUID acceptedMemberId;

	private Instant acceptedAt;

	private Instant revokedAt;

	@Column(updatable = false)
	private UUID replacesId;

	protected Invitation() {
	}

	public Invitation(UUID businessId, UUID roleId, Purpose purpose, String inviteeName, String email, String tokenDigest,
			UUID sentBy, Instant sentAt, Instant expiresAt, UUID replacesId) {
		this.businessId = businessId;
		this.roleId = roleId;
		this.purpose = purpose;
		this.inviteeName = inviteeName.strip();
		this.email = email == null || email.isBlank() ? null : email.strip();
		this.tokenDigest = tokenDigest;
		this.sentBy = sentBy;
		this.sentAt = sentAt;
		this.expiresAt = expiresAt;
		this.replacesId = replacesId;
	}

	/** The 24-hour limit applies to claiming. A claimed request waits for a decision however long it takes. */
	public boolean isLinkExpired(Instant now) {
		return status == Status.PENDING && !now.isBefore(expiresAt);
	}

	public void expire() {
		status = Status.EXPIRED;
	}

	public void claim(UUID userId, Instant now) {
		status = Status.AWAITING_APPROVAL;
		claimedBy = userId;
		claimedAt = now;
	}

	public void approve(UUID deciderId, UUID memberId, Instant now) {
		status = Status.ACCEPTED;
		decidedBy = deciderId;
		decidedAt = now;
		acceptedMemberId = memberId;
		acceptedAt = now;
	}

	/** Rejecting a claimed request or cancelling a link both end here. */
	public void revoke(UUID deciderId, Instant now) {
		if (claimedAt != null && decidedAt == null) {
			decidedBy = deciderId;
			decidedAt = now;
		}
		status = Status.REVOKED;
		revokedAt = now;
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getRoleId() {
		return roleId;
	}

	public Purpose getPurpose() {
		return purpose;
	}

	public Status getStatus() {
		return status;
	}

	public String getInviteeName() {
		return inviteeName;
	}

	public String getEmail() {
		return email;
	}

	public UUID getSentBy() {
		return sentBy;
	}

	public Instant getSentAt() {
		return sentAt;
	}

	public Instant getExpiresAt() {
		return expiresAt;
	}

	public UUID getClaimedBy() {
		return claimedBy;
	}

	public Instant getClaimedAt() {
		return claimedAt;
	}

	public UUID getDecidedBy() {
		return decidedBy;
	}

	public Instant getDecidedAt() {
		return decidedAt;
	}

	public UUID getAcceptedMemberId() {
		return acceptedMemberId;
	}

	public Instant getAcceptedAt() {
		return acceptedAt;
	}

	public Instant getRevokedAt() {
		return revokedAt;
	}

	public UUID getReplacesId() {
		return replacesId;
	}

}
