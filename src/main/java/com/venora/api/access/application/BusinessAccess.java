package com.venora.api.access.application;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.domain.BranchAssignment;
import com.venora.api.access.domain.BranchAssignmentRepository;
import com.venora.api.access.domain.BusinessMember;
import com.venora.api.access.domain.BusinessMemberRepository;
import com.venora.api.access.domain.Role;
import com.venora.api.access.domain.RolePermissionRepository;
import com.venora.api.access.domain.RoleRepository;
import com.venora.api.platform.application.SupportAccess;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.security.CurrentUser;
import com.venora.api.shared.security.VenoraPrincipal;

/**
 * The server-side check behind every staff action: business membership, role permission and branch assignment.
 */
@Service
public class BusinessAccess {

	private final BusinessMemberRepository members;

	private final RoleRepository roles;

	private final RolePermissionRepository rolePermissions;

	private final BranchAssignmentRepository assignments;

	private final SupportAccess support;

	BusinessAccess(BusinessMemberRepository members, RoleRepository roles, RolePermissionRepository rolePermissions,
			BranchAssignmentRepository assignments, SupportAccess support) {
		this.members = members;
		this.roles = roles;
		this.rolePermissions = rolePermissions;
		this.assignments = assignments;
		this.support = support;
	}

	/** Requires an active membership with the permission. */
	@Transactional(readOnly = true)
	public AccessContext require(UUID businessId, String permission) {
		AccessContext context = member(businessId);
		context.require(permission);
		return context;
	}

	/** Requires the permission at this branch. */
	@Transactional(readOnly = true)
	public AccessContext require(UUID businessId, String permission, UUID branchId) {
		AccessContext context = require(businessId, permission);
		context.requireBranch(branchId);
		return context;
	}

	/** Like {@link #require(UUID, String)}, but a platform admin with an open support case may read. */
	@Transactional(readOnly = true)
	public AccessContext requireRead(UUID businessId, String permission) {
		VenoraPrincipal me = CurrentUser.require();
		var membership = members.findByBusinessIdAndUserId(businessId, me.userId()).filter(BusinessMember::isActive);
		if (membership.isEmpty() && me.platformAdmin() && Permissions.SUPPORT_READ.contains(permission)) {
			UUID caseId = support.openCaseFor(businessId)
				.orElseThrow(() -> ApiException.forbidden(
						"Open a support case with a purpose before viewing this business's records."));
			return new AccessContext(businessId, me.userId(), null, "support", Permissions.SUPPORT_READ, true, Set.of(),
					caseId);
		}
		return require(businessId, permission);
	}

	@Transactional(readOnly = true)
	public AccessContext requireRead(UUID businessId, String permission, UUID branchId) {
		AccessContext context = requireRead(businessId, permission);
		context.requireBranch(branchId);
		return context;
	}

	/** The signed-in person's membership, if any, without failing. */
	@Transactional(readOnly = true)
	public java.util.Optional<AccessContext> find(UUID businessId) {
		return CurrentUser.findId()
			.flatMap(userId -> members.findByBusinessIdAndUserId(businessId, userId))
			.filter(BusinessMember::isActive)
			.map(this::context);
	}

	/** Any active member of the business. */
	@Transactional(readOnly = true)
	public AccessContext member(UUID businessId) {
		UUID userId = CurrentUser.id();
		BusinessMember member = members.findByBusinessIdAndUserId(businessId, userId)
			.filter(BusinessMember::isActive)
			.orElseThrow(() -> ApiException.forbidden("You are not a member of this business."));
		return context(member);
	}

	AccessContext context(BusinessMember member) {
		Role role = roles.findById(member.getRoleId()).orElseThrow();
		Set<String> permissions = Set.copyOf(rolePermissions.findCodes(role.getId()));
		boolean owner = role.getKind() == Role.Kind.OWNER;
		Set<UUID> branches = new HashSet<>();
		if (!owner) {
			assignments.findByMemberId(member.getId()).stream().map(BranchAssignment::getBranchId).forEach(branches::add);
		}
		return new AccessContext(member.getBusinessId(), member.getUserId(), member.getId(),
				role.getKind().name().toLowerCase(), permissions, owner, Set.copyOf(branches), null);
	}

}
