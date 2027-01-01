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

	private String decisionNote;

	protected ReservationChange() {
	}

	/** A guest's request to move a confirmed booking, priced by a quote the guest agreed to. Staff decide it. */
	public static ReservationChange proposal(UUID businessId, UUID reservationId, UUID proposedQuoteId,
			Map<String, Object> before, Map<String, Object> after, long difference, String reason, Instant consentAt) {
		ReservationChange c = new ReservationChange(businessId, reservationId, proposedQuoteId, null, null, "move",
				before, after, difference, reason, consentAt, null);
		c.state = "proposed";
		return c;
	}

	/** The requested move was made. */
	public void apply(UUID reviewerMemberId, Instant at) {
		requireProposed();
		state = "applied";
		reviewedBy = reviewerMemberId;
		decidedAt = at;
	}

	/** Declined by staff, or replaced by a newer request from the guest. */
	public void reject(UUID reviewerMemberId, String note, Instant at) {
		requireProposed();
		state = "rejected";
		reviewedBy = reviewerMemberId;
		decisionNote = note;
		decidedAt = at;
	}

	private void requireProposed() {
		if (!"proposed".equals(state)) {
			throw com.venora.api.shared.error.ApiException.conflict("change_closed",
					"This change request was already " + state + ".");
		}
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

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getProposedQuoteId() {
		return proposedQuoteId;
	}

	public UUID getReviewedBy() {
		return reviewedBy;
	}

	public Instant getConsentAt() {
		return consentAt;
	}

	public String getDecisionNote() {
		return decisionNote;
	}

}
