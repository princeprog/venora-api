package com.venora.api.venue.domain;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** A dated closure or change of hours. A space exception overrides the branch one. */
@Entity
@Table(schema = "venue", name = "calendar_exceptions")
public class CalendarException extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID branchId;

	@Column(updatable = false)
	private UUID spaceId;

	@Column(nullable = false, updatable = false)
	private LocalDate localDate;

	@Column(nullable = false, updatable = false)
	private boolean closed;

	@Column(updatable = false)
	private LocalTime opens;

	@Column(updatable = false)
	private LocalTime closes;

	@Column(nullable = false, updatable = false)
	private String reason;

	@Column(nullable = false)
	private boolean active = true;

	protected CalendarException() {
	}

	public CalendarException(UUID businessId, UUID branchId, UUID spaceId, LocalDate localDate, boolean closed,
			LocalTime opens, LocalTime closes, String reason) {
		this.businessId = businessId;
		this.branchId = branchId;
		this.spaceId = spaceId;
		this.localDate = localDate;
		this.closed = closed;
		this.opens = closed ? null : opens;
		this.closes = closed ? null : closes;
		this.reason = reason.strip();
	}

	public void deactivate() {
		active = false;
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

	public LocalDate getLocalDate() {
		return localDate;
	}

	public boolean isClosed() {
		return closed;
	}

	public LocalTime getOpens() {
		return opens;
	}

	public LocalTime getCloses() {
		return closes;
	}

	public String getReason() {
		return reason;
	}

	public boolean isActive() {
		return active;
	}

}
