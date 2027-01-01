package com.venora.api.payment.domain;

import java.time.Instant;
import java.util.UUID;

import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** One person's cash drawer session at a branch. Cash is recorded only inside an open shift. */
@Entity
@Table(schema = "payment", name = "register_shifts")
public class RegisterShift extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID branchId;

	@Column(nullable = false, updatable = false)
	private UUID openedBy;

	private UUID closedBy;

	@Column(nullable = false, updatable = false)
	private Instant openedAt;

	private Instant closedAt;

	@Column(nullable = false, updatable = false)
	private long openingCash;

	@Column(nullable = false)
	private String status = "open";

	protected RegisterShift() {
	}

	public RegisterShift(UUID businessId, UUID branchId, UUID openedBy, long openingCash, Instant openedAt) {
		this.businessId = businessId;
		this.branchId = branchId;
		this.openedBy = openedBy;
		this.openingCash = openingCash;
		this.openedAt = openedAt;
	}

	public void close(UUID memberId, Instant at) {
		if (!isOpen()) {
			throw ApiException.conflict("shift_closed", "This shift is already closed.");
		}
		status = "closed";
		closedBy = memberId;
		closedAt = at;
	}

	public boolean isOpen() {
		return "open".equals(status);
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getBranchId() {
		return branchId;
	}

	public UUID getOpenedBy() {
		return openedBy;
	}

	public UUID getClosedBy() {
		return closedBy;
	}

	public Instant getOpenedAt() {
		return openedAt;
	}

	public Instant getClosedAt() {
		return closedAt;
	}

	public long getOpeningCash() {
		return openingCash;
	}

	public String getStatus() {
		return status;
	}

}
