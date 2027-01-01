package com.venora.api.booking.domain;

import java.time.Instant;
import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/** Maintenance or another closure that blocks sections for a time. Canceled, never deleted. */
@Entity
@Table(schema = "booking", name = "blocked_schedules")
public class BlockedSchedule extends BaseEntity {

	public enum State {

		ACTIVE, CANCELED;

		@EnumeratedValue
		private final String value = name().toLowerCase();

	}

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID branchId;

	@Column(nullable = false, updatable = false)
	private UUID createdBy;

	@Column(nullable = false)
	private String reason;

	@Column(nullable = false)
	private Instant startsAt;

	@Column(nullable = false)
	private Instant endsAt;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private State state = State.ACTIVE;

	private Instant canceledAt;

	protected BlockedSchedule() {
	}

	public BlockedSchedule(UUID businessId, UUID branchId, UUID createdBy, String reason, Instant startsAt,
			Instant endsAt) {
		this.businessId = businessId;
		this.branchId = branchId;
		this.createdBy = createdBy;
		this.reason = reason.strip();
		this.startsAt = startsAt;
		this.endsAt = endsAt;
	}

	public void cancel(Instant at) {
		if (state == State.ACTIVE) {
			state = State.CANCELED;
			canceledAt = at;
		}
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getBranchId() {
		return branchId;
	}

	public UUID getCreatedBy() {
		return createdBy;
	}

	public String getReason() {
		return reason;
	}

	public Instant getStartsAt() {
		return startsAt;
	}

	public Instant getEndsAt() {
		return endsAt;
	}

	public State getState() {
		return state;
	}

	public Instant getCanceledAt() {
		return canceledAt;
	}

}
