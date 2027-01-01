package com.venora.api.access.application;

import java.util.Set;
import java.util.UUID;

import com.venora.api.shared.error.ApiException;

/**
 * What the signed-in person may do in one business. {@code branchIds} is empty when {@code allBranches} is true.
 * {@code supportCaseId} is set when a platform admin reads through a support case.
 */
public record AccessContext(UUID businessId, UUID userId, UUID memberId, String roleKind, Set<String> permissions,
		boolean allBranches, Set<UUID> branchIds, UUID supportCaseId) {

	public boolean has(String permission) {
		return permissions.contains(permission);
	}

	public boolean isOwner() {
		return "owner".equals(roleKind);
	}

	public boolean canAccessBranch(UUID branchId) {
		return allBranches || branchIds.contains(branchId);
	}

	public void requireBranch(UUID branchId) {
		if (!canAccessBranch(branchId)) {
			throw ApiException.forbidden("You are not assigned to this branch.");
		}
	}

	public void require(String permission) {
		if (!has(permission)) {
			throw ApiException.forbidden("Your role does not allow this.");
		}
	}

	/** Null means every branch; otherwise restrict queries to these. */
	public Set<UUID> branchFilter() {
		return allBranches ? null : branchIds;
	}

	public boolean isSupport() {
		return supportCaseId != null;
	}

}
