package com.venora.api.venue.domain;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * An hourly rate for a time window on a weekday or a special date. Rules are not edited: end one and add another, so
 * quotes already given keep their snapshot.
 */
@Entity
@Table(schema = "venue", name = "pricing_rules")
public class PricingRule extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID spaceId;

	@Column(nullable = false, updatable = false)
	private String name;

	@Column(nullable = false, updatable = false)
	private int priority;

	@Column(updatable = false)
	private Integer weekday;

	@Column(updatable = false)
	private LocalDate specialDate;

	@Column(nullable = false, updatable = false)
	private LocalTime starts;

	@Column(nullable = false, updatable = false)
	private LocalTime ends;

	/** Centavos per hour. */
	@Column(nullable = false, updatable = false)
	private long hourlyRate;

	@Column(nullable = false, updatable = false)
	private LocalDate validFrom;

	private LocalDate validTo;

	protected PricingRule() {
	}

	public PricingRule(UUID businessId, UUID spaceId, String name, int priority, Integer weekday, LocalDate specialDate,
			LocalTime starts, LocalTime ends, long hourlyRate, LocalDate validFrom, LocalDate validTo) {
		this.businessId = businessId;
		this.spaceId = spaceId;
		this.name = name.strip();
		this.priority = priority;
		this.weekday = weekday;
		this.specialDate = specialDate;
		this.starts = starts;
		this.ends = ends;
		this.hourlyRate = hourlyRate;
		this.validFrom = validFrom;
		this.validTo = validTo;
	}

	public boolean appliesOn(LocalDate date) {
		boolean valid = !date.isBefore(validFrom) && (validTo == null || !date.isAfter(validTo));
		if (!valid) {
			return false;
		}
		return specialDate != null ? specialDate.equals(date) : DayOfWeek.of(weekday) == date.getDayOfWeek();
	}

	public boolean isSpecial() {
		return specialDate != null;
	}

	public void endOn(LocalDate lastDay) {
		this.validTo = lastDay;
	}

	public UUID getSpaceId() {
		return spaceId;
	}

	public String getName() {
		return name;
	}

	public int getPriority() {
		return priority;
	}

	public Integer getWeekday() {
		return weekday;
	}

	public LocalDate getSpecialDate() {
		return specialDate;
	}

	public LocalTime getStarts() {
		return starts;
	}

	public LocalTime getEnds() {
		return ends;
	}

	public long getHourlyRate() {
		return hourlyRate;
	}

	public LocalDate getValidFrom() {
		return validFrom;
	}

	public LocalDate getValidTo() {
		return validTo;
	}

}
