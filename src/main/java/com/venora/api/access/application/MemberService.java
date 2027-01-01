package com.venora.api.access.application;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.domain.BranchAssignment;
import com.venora.api.access.domain.BranchAssignmentRepository;
import com.venora.api.access.domain.BusinessMember;
import com.venora.api.access.domain.BusinessMemberRepository;
import com.venora.api.access.domain.Role;
import com.venora.api.access.domain.RoleRepository;
import com.venora.api.business.application.BranchService;
import com.venora.api.business.application.BranchService.BranchView;
import com.venora.api.business.application.BusinessService;
import com.venora.api.identity.application.AccountService;
import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.persistence.AdvisoryLocks;
import com.venora.api.shared.security.CurrentUser;

/** The team of a business. Deactivating a member leaves their other businesses untouched. */
@Service
public class MemberService {

	private final BusinessMemberRepository members;

	private final RoleRepository roles;

	private final BranchAssignmentRepository assignments;

	private final RoleService roleService;

	private final BusinessAccess access;

	private final BranchService branches;

	private final BusinessService businesses;

	private final AccountService accounts;

	private final ActivityRecorder activity;

	private final AdvisoryLocks locks;

	private final Clock clock;

	MemberService(BusinessMemberRepository members, RoleRepository roles, BranchAssignmentRepository assignments,
			RoleService roleService, BusinessAccess access, BranchService branches, BusinessService businesses,
			AccountService accounts, ActivityRecorder activity, AdvisoryLocks locks, Clock clock) {
		this.members = members;
		this.roles = roles;
		this.assignments = assignments;
		this.roleService = roleService;
		this.access = access;
		this.branches = branches;
		this.businesses = businesses;
		this.accounts = accounts;
		this.activity = activity;
		this.locks = locks;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public List<MemberView> list(UUID businessId) {
		access.require(businessId, Permissions.STAFF_MANAGE);
		return views(members.findByBusinessIdOrderByJoinedAt(businessId));
	}

	@Transactional
	public MemberView update(UUID businessId, UUID memberId, UUID roleId, List<UUID> branchIds) {
		access.require(businessId, Permissions.STAFF_MANAGE);
		locks.lock("members", businessId);
		BusinessMember member = load(businessId, memberId);
		Role current = roles.findById(member.getRoleId()).orElseThrow();
		if (current.getKind() == Role.Kind.OWNER) {
			throw ApiException.conflict("owner_fixed", "Change the owner through an ownership transfer.");
		}
		Role role = roleService.load(businessId, roleId);
		if (role.getKind() == Role.Kind.OWNER) {
			throw ApiException.invalidField("roleId", "Use an ownership transfer to make someone the owner.");
		}
		requireBranches(businessId, branchIds);
		Map<String, Object> before = Map.of("roleId", member.getRoleId(), "branchIds", branchIds(member.getId()));
		member.changeRole(role.getId());
		assignments.deleteByMemberId(member.getId());
		assignments.flush();
		branchIds.stream().distinct().forEach(b -> assignments.save(new BranchAssignment(businessId, member.getId(), b)));
		activity.record(businessId, "member.updated", "business_member", memberId, before,
				Map.of("roleId", role.getId(), "branchIds", branchIds), null);
		return views(List.of(member)).getFirst();
	}

	@Transactional
	public MemberView deactivate(UUID businessId, UUID memberId, String reason) {
		AccessContext context = access.require(businessId, Permissions.STAFF_MANAGE);
		BusinessMember member = load(businessId, memberId);
		if (member.getId().equals(context.memberId())) {
			throw ApiException.conflict("cannot_deactivate_self", "You cannot deactivate yourself.");
		}
		if (roles.findById(member.getRoleId()).orElseThrow().getKind() == Role.Kind.OWNER) {
			throw ApiException.conflict("owner_fixed", "Change the owner through an ownership transfer.");
		}
		if (member.isActive()) {
			member.deactivate(Instant.now(clock));
			activity.record(businessId, "member.deactivated", "business_member", memberId, Map.of("status", "active"),
				Map.of("status", "deactivated"), reason);
		}
		return views(List.of(member)).getFirst();
	}

	/** Businesses the signed-in person belongs to, for choosing a venue after sign-in. */
	@Transactional(readOnly = true)
	public List<MembershipView> mine() {
		UUID userId = CurrentUser.id();
		List<BusinessMember> mine = members.findByUserIdAndStatus(userId, BusinessMember.Status.ACTIVE);
		var businessViews = businesses.getAll(mine.stream().map(BusinessMember::getBusinessId).toList());
		List<MembershipView> result = new ArrayList<>();
		for (BusinessMember member : mine) {
			AccessContext context = access.context(member);
			var business = businessViews.get(member.getBusinessId());
			List<BranchView> visible = branches.all(member.getBusinessId())
				.stream()
				.filter(b -> context.canAccessBranch(b.id()))
				.toList();
			Role role = roles.findById(member.getRoleId()).orElseThrow();
			result.add(new MembershipView(member.getId(), business.id(), business.name(), business.slug(),
					business.state(), business.publishedAt() != null, role.getId(), role.getName(),
					context.roleKind(), context.permissions(), context.allBranches(), visible));
		}
		return result;
	}

	void requireBranches(UUID businessId, List<UUID> branchIds) {
		if (branchIds == null || branchIds.isEmpty()) {
			throw ApiException.invalidField("branchIds", "Managers and receptionists need at least one branch.");
		}
		branches.requireActive(businessId, branchIds, "branchIds");
	}

	private List<UUID> branchIds(UUID memberId) {
		return assignments.findByMemberId(memberId).stream().map(BranchAssignment::getBranchId).toList();
	}

	private BusinessMember load(UUID businessId, UUID memberId) {
		return members.findByIdAndBusinessId(memberId, businessId).orElseThrow(() -> ApiException.notFound("Member"));
	}

	private List<MemberView> views(List<BusinessMember> list) {
		var people = accounts.summaries(list.stream().map(BusinessMember::getUserId).toList());
		Map<UUID, Role> roleById = new HashMap<>();
		roles.findAllById(list.stream().map(BusinessMember::getRoleId).distinct().toList())
			.forEach(r -> roleById.put(r.getId(), r));
		Map<UUID, List<UUID>> branchesByMember = new HashMap<>();
		assignments.findByMemberIdIn(list.stream().map(BusinessMember::getId).toList())
			.forEach(a -> branchesByMember.computeIfAbsent(a.getMemberId(), k -> new ArrayList<>()).add(a.getBranchId()));
		return list.stream().map(m -> {
			var person = people.get(m.getUserId());
			Role role = roleById.get(m.getRoleId());
			return new MemberView(m.getId(), m.getUserId(), person.name(), person.email(), role.getId(), role.getName(),
					role.getKind().name().toLowerCase(), m.getStatus().name().toLowerCase(),
					Set.copyOf(branchesByMember.getOrDefault(m.getId(), List.of())), m.getJoinedAt(),
					m.getDeactivatedAt());
		}).toList();
	}

	public record MemberView(UUID id, UUID userId, String name, String email, UUID roleId, String roleName,
			String roleKind, String status, Set<UUID> branchIds, Instant joinedAt, Instant deactivatedAt) {
	}

	public record MembershipView(UUID memberId, UUID businessId, String businessName, String slug, String businessState,
			boolean published, UUID roleId, String roleName, String roleKind, Set<String> permissions,
			boolean allBranches, List<BranchView> branches) {
	}

}
