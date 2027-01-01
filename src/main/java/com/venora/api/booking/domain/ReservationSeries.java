package com.venora.api.booking.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/**
 * A repeat booking: the pattern the organizer asked for. Only the dates they selected became reservations, and each
 * keeps its own reference, balance and history.
 */
@Entity
@Table(schema = "booking", name = "reservation_series")
public class ReservationSeries extends BaseEntity {

	public enum State {

		ACTIVE, CANCELED;

		@EnumeratedValue
		private final String value = name().toLowerCase();

		public String value() {
			return value;
		}

	}

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID branchId;

	@Column(nullable = false, updatable = false)
	private UUID spaceId;

	@Column(nullable = false, updatable = false)
	private UUID customerId;

	@Column(updatable = false)
	private UUID createdBy;

	@Column(nullable = false, updatable = false)
	private String recurrence = "weekly";

	@Column(nullable = false, updatable = false)
	private Instant firstStart;

	@Column(nullable = false, updatable = false)
	private int durationMin;

	@Column(nullable = false, updatable = false)
	private LocalDate untilDate;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private State state = State.ACTIVE;

	protected ReservationSeries() {
	}

	public ReservationSeries(UUID businessId, UUID branchId, UUID spaceId, UUID customerId, UUID createdBy,
			Instant firstStart, int durationMin, LocalDate untilDate) {
		this.businessId = businessId;
		this.branchId = branchId;
		this.spaceId = spaceId;
		this.customerId = customerId;
		this.createdBy = createdBy;
		this.firstStart = firstStart;
		this.durationMin = durationMin;
		this.untilDate = untilDate;
	}

	public void cancel() {
		state = State.CANCELED;
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getBranchId() {
		return branchId;
	}

	public UUID getSpaceId() {
		return spaceId;
	}

	public UUID getCustomerId() {
		return customerId;
	}

	public String getRecurrence() {
		return recurrence;
	}

	public Instant getFirstStart() {
		return firstStart;
	}

	public int getDurationMin() {
		return durationMin;
	}

	public LocalDate getUntilDate() {
		return untilDate;
	}

	public State getState() {
		return state;
	}

}
