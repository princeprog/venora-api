package com.venora.api.booking.domain;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** A move, extension or cancellation with what it was before and after, and the guest's consent to a new price. */
@Entity
@Table(schema = "booking", name = "reservation_changes")
public class ReservationChange extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID reservationId;

	@Column(updatable = false)
	private UUID proposedQuoteId;

	@Column(updatable = false)
	private UUID requestedBy;

	private UUID reviewedBy;

	@Column(nullable = false, updatable = false)
	private String kind;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(nullable = false, updatable = false)
	private Map<String, Object> before;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(nullable = false, updatable = false)
	private Map<String, Object> after;

	@Column(nullable = false, updatable = false)
	private long difference;

	private String reason;

	@Column(nullable = false)
	private String state;

	private Instant consentAt;

	private Instant decidedAt;

	protected ReservationChange() {
	}

	public ReservationChange(UUID businessId, UUID reservationId, UUID proposedQuoteId, UUID requestedBy,
			UUID reviewedBy, String kind, Map<String, Object> before, Map<String, Object> after, long difference,
			String reason, Instant consentAt, Instant decidedAt) {
		this.businessId = businessId;
		this.reservationId = reservationId;
		this.proposedQuoteId = proposedQuoteId;
		this.requestedBy = requestedBy;
		this.reviewedBy = reviewedBy;
		this.kind = kind;
		this.before = before;
		this.after = after;
		this.difference = difference;
		this.reason = reason;
		this.state = "applied";
		this.consentAt = consentAt;
		this.decidedAt = decidedAt;
	}

	public UUID getReservationId() {
		return reservationId;
	}

	public String getKind() {
		return kind;
	}

	public Map<String, Object> getBefore() {
		return before;
	}

	public Map<String, Object> getAfter() {
		return after;
	}

	public long getDifference() {
		return difference;
	}

	public String getReason() {
		return reason;
	}

	public String getState() {
		return state;
	}

	public Instant getDecidedAt() {
		return decidedAt;
	}

}
