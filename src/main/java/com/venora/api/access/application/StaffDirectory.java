package com.venora.api.access.application;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.domain.BusinessMember;
import com.venora.api.access.domain.BusinessMemberRepository;
import com.venora.api.identity.application.AccountService;

/** Who should hear about something at a branch: active members whose role has a permission there. */
@Service
public class StaffDirectory {

	private final BusinessMemberRepository members;

	private final BusinessAccess access;

	private final AccountService accounts;

	StaffDirectory(BusinessMemberRepository members, BusinessAccess access, AccountService accounts) {
		this.members = members;
		this.access = access;
		this.accounts = accounts;
	}

	@Transactional(readOnly = true)
	public List<StaffContact> withPermission(UUID businessId, UUID branchId, String permission) {
		List<AccessContext> matching = members.findByBusinessIdOrderByJoinedAt(businessId)
			.stream()
			.filter(BusinessMember::isActive)
			.map(access::context)
			.filter(c -> c.has(permission) && (branchId == null || c.canAccessBranch(branchId)))
			.toList();
		var users = accounts.summaries(matching.stream().map(AccessContext::userId).toList());
		return matching.stream()
			.map(c -> users.get(c.userId()))
			.filter(u -> u != null && u.active())
			.map(u -> new StaffContact(u.id(), u.name(), u.email()))
			.toList();
	}

	public record StaffContact(UUID userId, String name, String email) {
	}

}
