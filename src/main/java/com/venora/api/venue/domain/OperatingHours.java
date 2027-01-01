package com.venora.api.venue.domain;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** One opening period on a weekday. A null space means the branch default. */
@Entity
@Table(schema = "venue", name = "operating_hours")
public class OperatingHours extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID branchId;

	@Column(updatable = false)
	private UUID spaceId;

	@Column(nullable = false, updatable = false)
	private int weekday;

	@Column(nullable = false, updatable = false)
	private LocalTime opens;

	@Column(nullable = false, updatable = false)
	private LocalTime closes;

	@Column(nullable = false, updatable = false)
	private LocalDate effectiveFrom;

	private LocalDate effectiveTo;

	protected OperatingHours() {
	}

	public OperatingHours(UUID businessId, UUID branchId, UUID spaceId, int weekday, LocalTime opens, LocalTime closes,
			LocalDate effectiveFrom) {
		this.businessId = businessId;
		this.branchId = branchId;
		this.spaceId = spaceId;
		this.weekday = weekday;
		this.opens = opens;
		this.closes = closes;
		this.effectiveFrom = effectiveFrom;
	}

	public boolean appliesOn(LocalDate date) {
		return !date.isBefore(effectiveFrom) && (effectiveTo == null || !date.isAfter(effectiveTo));
	}

	public void endOn(LocalDate lastDay) {
		this.effectiveTo = lastDay;
	}

	public UUID getBranchId() {
		return branchId;
	}

	public UUID getSpaceId() {
		return spaceId;
	}

	public int getWeekday() {
		return weekday;
	}

	public LocalTime getOpens() {
		return opens;
	}

	public LocalTime getCloses() {
		return closes;
	}

	public LocalDate getEffectiveFrom() {
		return effectiveFrom;
	}

	public LocalDate getEffectiveTo() {
		return effectiveTo;
	}

}
