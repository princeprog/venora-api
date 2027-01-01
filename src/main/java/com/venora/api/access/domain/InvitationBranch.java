package com.venora.api.access.domain;

import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(schema = "access", name = "invitation_branches")
public class InvitationBranch extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID invitationId;

	@Column(nullable = false, updatable = false)
	private UUID branchId;

	protected InvitationBranch() {
	}

	public InvitationBranch(UUID businessId, UUID invitationId, UUID branchId) {
		this.businessId = businessId;
		this.invitationId = invitationId;
		this.branchId = branchId;
	}

	public UUID getInvitationId() {
		return invitationId;
	}

	public UUID getBranchId() {
		return branchId;
	}

}
