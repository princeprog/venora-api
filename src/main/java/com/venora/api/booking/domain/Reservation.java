package com.venora.api.booking.domain;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/** A booking. Its state says where it is in the lifecycle; payments are tracked separately. */
@Entity
@Table(schema = "booking", name = "reservations")
public class Reservation extends BaseEntity {

	public enum State {

		HELD, UNDER_REVIEW, CONFIRMED, CHECKED_IN, COMPLETED, EXPIRED, CANCELED, NO_SHOW;

		@EnumeratedValue
		private final String value = name().toLowerCase();

		/** States whose time is still reserved. */
		public static final Set<State> OPEN = EnumSet.of(HELD, UNDER_REVIEW, CONFIRMED, CHECKED_IN);

		public String value() {
			return value;
		}

	}

	public enum Source {

		ONLINE, WALK_IN, PHONE, WAITLIST, SERIES, PLAY;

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

	@Column(nullable = false)
	private UUID spaceId;

	@Column(nullable = false, updatable = false)
	private UUID customerId;

	@Column(nullable = false)
	private UUID quoteId;

	@Column(updatable = false)
	private UUID createdBy;

	@Column(nullable = false, updatable = false)
	private String reference;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, updatable = false)
	private Source source;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private State state;

	@Column(nullable = false)
	private Instant startsAt;

	@Column(nullable = false)
	private Instant endsAt;

	private Instant holdUntil;

	private Instant reviewDue;

	private Instant correctionUntil;

	@Column(nullable = false)
	private Instant checkedTermsAt;

	@Column(nullable = false)
	private long total;

	@Column(nullable = false)
	private long deposit;

	@Column(nullable = false, updatable = false)
	private String currency = "PHP";

	private String staffNote;

	private Instant reviewEscalatedAt;

	private UUID seriesId;

	private Instant remindedAt;

	@Version
	private long version;

	protected Reservation() {
	}

	public Reservation(Quote quote, UUID customerId, UUID createdBy, String reference, Source source,
			Instant termsAcceptedAt, Instant holdUntil, String staffNote) {
		this.businessId = quote.getBusinessId();
		this.branchId = quote.getBranchId();
		this.spaceId = quote.getSpaceId();
		this.customerId = customerId;
		this.quoteId = quote.getId();
		this.createdBy = createdBy;
		this.reference = reference;
		this.source = source;
		this.startsAt = quote.getStartsAt();
		this.endsAt = quote.getEndsAt();
		this.total = quote.getTotal();
		this.deposit = quote.getDeposit();
		this.checkedTermsAt = termsAcceptedAt;
		this.staffNote = staffNote;
		if (deposit == 0) {
			this.state = State.CONFIRMED;
		}
		else {
			this.state = State.HELD;
			this.holdUntil = holdUntil;
		}
	}

	/** An unpaid hold ran out, a correction window lapsed, or a partial payment reached the start time. */
	public void expire() {
		require(EnumSet.of(State.HELD, State.UNDER_REVIEW), "expire");
		state = State.EXPIRED;
	}

	/** Proof arrived before the deadline: the slot stays blocked until staff decide. */
	public void startReview(Instant reviewDue) {
		require(EnumSet.of(State.HELD), "go to review");
		state = State.UNDER_REVIEW;
		this.reviewDue = reviewDue;
		this.reviewEscalatedAt = null;
	}

	/** Verified money covers the deposit, or a manager approved an exception. */
	public void confirm() {
		require(EnumSet.of(State.HELD, State.UNDER_REVIEW), "be confirmed");
		state = State.CONFIRMED;
		holdUntil = null;
		reviewDue = null;
	}

	public boolean correctionUsed() {
		return correctionUntil != null;
	}

	/** After a rejected proof: one short window to send a corrected one. */
	public void reopenForCorrection(Instant until) {
		require(EnumSet.of(State.UNDER_REVIEW), "reopen for correction");
		state = State.HELD;
		correctionUntil = until;
		holdUntil = until;
		reviewDue = null;
	}

	public void markEscalated(Instant at) {
		reviewEscalatedAt = at;
	}

	public void checkIn() {
		require(EnumSet.of(State.CONFIRMED), "check in");
		state = State.CHECKED_IN;
	}

	public void complete() {
		require(EnumSet.of(State.CHECKED_IN), "be completed");
		state = State.COMPLETED;
	}

	public void markNoShow() {
		require(EnumSet.of(State.CONFIRMED), "be marked as a no-show");
		state = State.NO_SHOW;
	}

	public void cancel() {
		require(EnumSet.of(State.HELD, State.UNDER_REVIEW, State.CONFIRMED), "be canceled");
		state = State.CANCELED;
		holdUntil = null;
		reviewDue = null;
	}

	/** Moves the booking once the new allocations are secured. Terms and charges stay as saved. */
	public void moveTo(UUID spaceId, Instant startsAt, Instant endsAt) {
		require(EnumSet.of(State.HELD, State.UNDER_REVIEW, State.CONFIRMED, State.CHECKED_IN), "be moved");
		this.spaceId = spaceId;
		this.startsAt = startsAt;
		this.endsAt = endsAt;
	}

	/** The day-before reminder was written to the outbox. */
	public void markReminded(Instant at) {
		if (remindedAt == null) {
			remindedAt = at;
		}
	}

	/** One date of a repeat booking. Set once, in the transaction that books the series. */
	public void joinSeries(UUID seriesId) {
		if (this.seriesId != null) {
			throw new IllegalStateException("Already part of a series");
		}
		this.seriesId = seriesId;
	}

	public void note(String staffNote) {
		this.staffNote = staffNote;
	}

	public boolean holdLapsed(Instant now) {
		return state == State.HELD && holdUntil != null && !now.isBefore(holdUntil);
	}

	protected void require(Set<State> allowed, String action) {
		if (!allowed.contains(state)) {
			throw ApiException.conflict("invalid_state",
					"A booking that is " + state.value().replace('_', ' ') + " cannot " + action + ".");
		}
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

	public UUID getQuoteId() {
		return quoteId;
	}

	public UUID getCreatedBy() {
		return createdBy;
	}

	public String getReference() {
		return reference;
	}

	public Source getSource() {
		return source;
	}

	public State getState() {
		return state;
	}

	public Instant getStartsAt() {
		return startsAt;
	}

	public Instant getEndsAt() {
		return endsAt;
	}

	public Instant getHoldUntil() {
		return holdUntil;
	}

	public Instant getReviewDue() {
		return reviewDue;
	}

	public Instant getCorrectionUntil() {
		return correctionUntil;
	}

	public Instant getCheckedTermsAt() {
		return checkedTermsAt;
	}

	public long getTotal() {
		return total;
	}

	public long getDeposit() {
		return deposit;
	}

	public String getCurrency() {
		return currency;
	}

	public Instant getReviewEscalatedAt() {
		return reviewEscalatedAt;
	}

	public UUID getSeriesId() {
		return seriesId;
	}

	public String getStaffNote() {
		return staffNote;
	}

}
