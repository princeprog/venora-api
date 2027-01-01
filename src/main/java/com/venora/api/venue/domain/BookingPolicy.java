package com.venora.api.venue.domain;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** A version of a space's booking rules. Versions are never edited; add a new one. */
@Entity
@Immutable
@Table(schema = "venue", name = "booking_policies")
public class BookingPolicy extends BaseEntity {

	@Column(nullable = false)
	private UUID businessId;

	@Column(nullable = false)
	private UUID spaceId;

	@Column(nullable = false)
	private int version;

	@Column(nullable = false)
	private LocalDate startDate;

	@Column(nullable = false)
	private int intervalMin;

	@Column(nullable = false)
	private int minDurationMin;

	@Column(nullable = false)
	private int maxDurationMin;

	@Column(nullable = false)
	private int noticeMin;

	@Column(nullable = false)
	private int bufferMin;

	@Column(nullable = false)
	private int holdMin;

	@Column(nullable = false)
	private int graceMin;

	@Column(nullable = false)
	private int depositBps;

	@Column(nullable = false)
	private int cancelMin;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(nullable = false)
	private Map<String, Object> terms;

	protected BookingPolicy() {
	}

	public BookingPolicy(UUID businessId, UUID spaceId, int version, LocalDate startDate, Rules rules) {
		this.businessId = businessId;
		this.spaceId = spaceId;
		this.version = version;
		this.startDate = startDate;
		this.intervalMin = rules.intervalMin();
		this.minDurationMin = rules.minDurationMin();
		this.maxDurationMin = rules.maxDurationMin();
		this.noticeMin = rules.noticeMin();
		this.bufferMin = rules.bufferMin();
		this.holdMin = rules.holdMin();
		this.graceMin = rules.graceMin();
		this.depositBps = rules.depositBps();
		this.cancelMin = rules.cancelMin();
		this.terms = rules.terms() == null ? Map.of() : rules.terms();
	}

	public Rules rules() {
		return new Rules(intervalMin, minDurationMin, maxDurationMin, noticeMin, bufferMin, holdMin, graceMin, depositBps,
				cancelMin, terms);
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getSpaceId() {
		return spaceId;
	}

	public int getVersion() {
		return version;
	}

	public LocalDate getStartDate() {
		return startDate;
	}

	/** Durations in minutes; deposit in basis points (5000 = 50%). */
	public record Rules(int intervalMin, int minDurationMin, int maxDurationMin, int noticeMin, int bufferMin,
			int holdMin, int graceMin, int depositBps, int cancelMin, Map<String, Object> terms) {
	}

}
