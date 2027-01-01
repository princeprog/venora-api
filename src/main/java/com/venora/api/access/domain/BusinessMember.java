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

/** A person's role in one business. Created only when an invitation is approved. */
@Entity
@Table(schema = "access", name = "business_members")
public class BusinessMember extends BaseEntity {

	public enum Status {

		ACTIVE, DEACTIVATED;

		@EnumeratedValue
		private final String value = name().toLowerCase();

	}

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID userId;

	@Column(nullable = false)
	private UUID roleId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private Status status = Status.ACTIVE;

	private Instant joinedAt;

	private Instant deactivatedAt;

	protected BusinessMember() {
	}

	public BusinessMember(UUID businessId, UUID userId, UUID roleId, Instant joinedAt) {
		this.businessId = businessId;
		this.userId = userId;
		this.roleId = roleId;
		this.joinedAt = joinedAt;
	}

	public void changeRole(UUID roleId) {
		this.roleId = roleId;
	}

	public void deactivate(Instant now) {
		status = Status.DEACTIVATED;
		deactivatedAt = now;
	}

	/** A returning person gets a new role through a new approved invitation. */
	public void rejoin(UUID roleId, Instant now) {
		this.roleId = roleId;
		status = Status.ACTIVE;
		deactivatedAt = null;
		joinedAt = now;
	}

	public boolean isActive() {
		return status == Status.ACTIVE;
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getUserId() {
		return userId;
	}

	public UUID getRoleId() {
		return roleId;
	}

	public Status getStatus() {
		return status;
	}

	public Instant getJoinedAt() {
		return joinedAt;
	}

	public Instant getDeactivatedAt() {
		return deactivatedAt;
	}

}
