package com.venora.api.access.domain;

import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** Limits where a manager's or receptionist's permissions apply. Owners cover every branch. */
@Entity
@Table(schema = "access", name = "branch_assignments")
public class BranchAssignment extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID memberId;

	@Column(nullable = false, updatable = false)
	private UUID branchId;

	protected BranchAssignment() {
	}

	public BranchAssignment(UUID businessId, UUID memberId, UUID branchId) {
		this.businessId = businessId;
		this.memberId = memberId;
		this.branchId = branchId;
	}

	public UUID getMemberId() {
		return memberId;
	}

	public UUID getBranchId() {
		return branchId;
	}

}
