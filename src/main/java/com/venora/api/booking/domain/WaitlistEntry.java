package com.venora.api.booking.domain;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/**
 * A guest waiting for one taken time on one space. When the time opens, the oldest waiting entry gets one exclusive
 * offer; an entry whose offer is declined or runs out leaves the queue, so a late answer cannot reclaim the time.
 */
@Entity
@Table(schema = "booking", name = "waitlist_entries")
public class WaitlistEntry extends BaseEntity {

	public enum State {

		WAITING, OFFERED, BOOKED, LAPSED, CANCELED;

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
	private Instant startsAt;

	@Column(nullable = false, updatable = false)
	private Instant endsAt;

	@Column(nullable = false, updatable = false)
	private Instant queuedAt;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private State state = State.WAITING;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(nullable = false, updatable = false)
	private Map<String, Object> needs;

	@Column(nullable = false, updatable = false)
	private String tokenDigest;

	private Instant closedAt;

	private String closeReason;

	protected WaitlistEntry() {
	}

	public WaitlistEntry(UUID businessId, UUID branchId, UUID spaceId, UUID customerId, UUID createdBy,
			Instant startsAt, Instant endsAt, Instant queuedAt, Map<String, Object> needs, String tokenDigest) {
		this.businessId = businessId;
		this.branchId = branchId;
		this.spaceId = spaceId;
		this.customerId = customerId;
		this.createdBy = createdBy;
		this.startsAt = startsAt;
		this.endsAt = endsAt;
		this.queuedAt = queuedAt;
		this.needs = needs;
		this.tokenDigest = tokenDigest;
	}

	public boolean isOpen() {
		return state == State.WAITING || state == State.OFFERED;
	}

	public void offered() {
		require(State.WAITING, "offer");
		state = State.OFFERED;
	}

	public void booked(Instant at) {
		require(State.OFFERED, "book");
		close(State.BOOKED, at, null);
	}

	/** The offer was declined or ran out, or the time passed before anything opened. */
	public void lapse(Instant at, String reason) {
		if (isOpen()) {
			close(State.LAPSED, at, reason);
		}
	}

	public void cancel(Instant at, String reason) {
		if (!isOpen()) {
			throw ApiException.conflict("invalid_state", "This waiting-list request is already closed.");
		}
		close(State.CANCELED, at, reason);
	}

	private void close(State to, Instant at, String reason) {
		state = to;
		closedAt = at;
		closeReason = reason;
	}

	private void require(State from, String action) {
		if (state != from) {
			throw ApiException.conflict("invalid_state", "Cannot " + action + " a request that is " + state.value() + ".");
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

	public UUID getCreatedBy() {
		return createdBy;
	}

	public Instant getStartsAt() {
		return startsAt;
	}

	public Instant getEndsAt() {
		return endsAt;
	}

	public Instant getQueuedAt() {
		return queuedAt;
	}

	public State getState() {
		return state;
	}

	public Map<String, Object> getNeeds() {
		return needs;
	}

	public Instant getClosedAt() {
		return closedAt;
	}

	public String getCloseReason() {
		return closeReason;
	}

}
