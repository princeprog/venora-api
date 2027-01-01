package com.venora.api.payment.domain;

import java.time.Instant;
import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/** Expected and counted money for one method when a shift closes. A difference needs a note. */
@Entity
@Table(schema = "payment", name = "shift_totals")
public class ShiftTotal extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID shiftId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, updatable = false)
	private PaymentMethod method;

	@Column(nullable = false, updatable = false)
	private long expected;

	@Column(nullable = false, updatable = false)
	private long counted;

	@Column(updatable = false)
	private String notes;

	private UUID reviewedBy;

	private Instant reviewedAt;

	protected ShiftTotal() {
	}

	public ShiftTotal(UUID businessId, UUID shiftId, PaymentMethod method, long expected, long counted, String notes) {
		this.businessId = businessId;
		this.shiftId = shiftId;
		this.method = method;
		this.expected = expected;
		this.counted = counted;
		this.notes = notes;
	}

	public void review(UUID memberId, Instant at) {
		if (reviewedAt == null) {
			reviewedBy = memberId;
			reviewedAt = at;
		}
	}

	public UUID getShiftId() {
		return shiftId;
	}

	public PaymentMethod getMethod() {
		return method;
	}

	public long getExpected() {
		return expected;
	}

	public long getCounted() {
		return counted;
	}

	public long getDifference() {
		return counted - expected;
	}

	public String getNotes() {
		return notes;
	}

	public UUID getReviewedBy() {
		return reviewedBy;
	}

	public Instant getReviewedAt() {
		return reviewedAt;
	}

}
