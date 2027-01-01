package com.venora.api.payment.domain;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.Immutable;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/** A change to what a booking owes after the quote: repricing, extra time, add-ons, discounts, fees. Append-only. */
@Entity
@Immutable
@Table(schema = "payment", name = "adjustments")
public class Adjustment extends BaseEntity {

	public enum Kind {

		REPRICE, EXTRA_TIME, EXTRA, DISCOUNT, CANCELLATION, FEE, CORRECTION;

		@EnumeratedValue
		private final String value = name().toLowerCase();

		public String value() {
			return value;
		}

		public static Kind of(String text) {
			for (Kind k : values()) {
				if (k.value.equals(text)) {
					return k;
				}
			}
			return null;
		}

	}

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID reservationId;

	@Column(updatable = false)
	private UUID approvedBy;

	@Column(updatable = false)
	private UUID changeId;

	@Column(nullable = false, updatable = false)
	private long amount;

	@Column(nullable = false, updatable = false)
	private String reason;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, updatable = false)
	private Kind kind;

	@Column(nullable = false, updatable = false)
	private Instant postedAt;

	protected Adjustment() {
	}

	public Adjustment(UUID businessId, UUID reservationId, UUID approvedBy, UUID changeId, Kind kind, long amount,
			String reason, Instant postedAt) {
		this.businessId = businessId;
		this.reservationId = reservationId;
		this.approvedBy = approvedBy;
		this.changeId = changeId;
		this.kind = kind;
		this.amount = amount;
		this.reason = reason;
		this.postedAt = postedAt;
	}

	public UUID getReservationId() {
		return reservationId;
	}

	public UUID getApprovedBy() {
		return approvedBy;
	}

	public UUID getChangeId() {
		return changeId;
	}

	public long getAmount() {
		return amount;
	}

	public String getReason() {
		return reason;
	}

	public Kind getKind() {
		return kind;
	}

	public Instant getPostedAt() {
		return postedAt;
	}

}
