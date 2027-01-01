package com.venora.api.access.application;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.application.AccessEvents.MemberJoined;
import com.venora.api.access.application.AccessEvents.OwnerApproved;
import com.venora.api.access.domain.BranchAssignment;
import com.venora.api.access.domain.BranchAssignmentRepository;
import com.venora.api.access.domain.BusinessMember;
import com.venora.api.access.domain.BusinessMemberRepository;
import com.venora.api.access.domain.Invitation;
import com.venora.api.access.domain.Invitation.Purpose;
import com.venora.api.access.domain.Invitation.Status;
import com.venora.api.access.domain.InvitationBranch;
import com.venora.api.access.domain.InvitationBranchRepository;
import com.venora.api.access.domain.InvitationEvent;
import com.venora.api.access.domain.InvitationEvent.Action;
import com.venora.api.access.domain.InvitationEventRepository;
import com.venora.api.access.domain.InvitationRepository;
import com.venora.api.access.domain.OwnershipTransfer;
import com.venora.api.access.domain.OwnershipTransferRepository;
import com.venora.api.access.domain.Role;
import com.venora.api.access.domain.RoleRepository;
import com.venora.api.billing.application.PlanLimits;
import com.venora.api.billing.application.SubscriptionService;
import com.venora.api.business.application.BranchService;
import com.venora.api.business.application.BusinessService;
import com.venora.api.config.VenoraProperties;
import com.venora.api.identity.application.AccountService;
import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.persistence.AdvisoryLocks;
import com.venora.api.shared.security.CurrentUser;
import com.venora.api.shared.security.Tokens;
import com.venora.api.shared.security.VenoraPrincipal;

/**
 * Invitations by copied link plus approval. The platform admin handles owner links; owners handle staff links. A link
 * works for one person for 24 hours. Accepting claims it and waits for approval; approval rechecks everything and
 * creates the membership in one transaction.
 */
@Service
public class InvitationService {

	private final InvitationRepository invitations;

	private final InvitationBranchRepository invitationBranches;

	private final InvitationEventRepository history;

	private final OwnershipTransferRepository transfers;

	private final BusinessMemberRepository members;

	private final BranchAssignmentRepository assignments;

	private final RoleRepository roles;

	private final RoleService roleService;

	private final MemberService memberService;

	private final BusinessAccess access;

	private final BusinessService businesses;

	private final BranchService branches;

	private final SubscriptionService subscriptions;

	private final AccountService accounts;

	private final ActivityRecorder activity;

	private final AdvisoryLocks locks;

	private final ApplicationEventPublisher events;

	private final VenoraProperties properties;

	private final Clock clock;

	InvitationService(InvitationRepository invitations, InvitationBranchRepository invitationBranches,
			InvitationEventRepository history, OwnershipTransferRepository transfers, BusinessMemberRepository members,
			BranchAssignmentRepository assignments, RoleRepository roles, RoleService roleService,
			MemberService memberService, BusinessAccess access, BusinessService businesses, BranchService branches,
			SubscriptionService subscriptions, AccountService accounts, ActivityRecorder activity, AdvisoryLocks locks,
			ApplicationEventPublisher events, VenoraProperties properties, Clock clock) {
		this.invitations = invitations;
		this.invitationBranches = invitationBranches;
		this.history = history;
		this.transfers = transfers;
		this.members = members;
		this.assignments = assignments;
		this.roles = roles;
		this.roleService = roleService;
		this.memberService = memberService;
		this.access = access;
		this.businesses = businesses;
		this.branches = branches;
		this.subscriptions = subscriptions;
		this.accounts = accounts;
		this.activity = activity;
		this.locks = locks;
		this.events = events;
		this.properties = properties;
		this.clock = clock;
	}

	// ----- Creating links

	/** Platform admin invites the first owner of a pending business. */
	@Transactional
	public IssuedInvitation inviteFirstOwner(UUID businessId, String inviteeName, String email) {
		UUID adminId = CurrentUser.requirePlatformAdmin().userId();
		var business = businesses.get(businessId);
		if (!"pending".equals(business.state())) {
			throw ApiException.conflict("business_not_pending",
					"This business already has an owner. Use an ownership transfer instead.");
		}
		locks.lock("members", businessId);
		requireNoOpenOwnerLink(businessId);
		Role owner = roleService.ownerRole(businessId);
		return issue(new Draft(businessId, owner.getId(), Purpose.FIRST_OWNER, inviteeName, email, null), List.of(),
				adminId);
	}

	/**
	 * Platform admin verified a transfer request and invites the successor. Ownership changes only on approval.
	 */
	@Transactional
	public IssuedInvitation startOwnershipTransfer(UUID businessId, String inviteeName, String email, String reason) {
		UUID adminId = CurrentUser.requirePlatformAdmin().userId();
		if (!businesses.get(businessId).active()) {
			throw ApiException.conflict("business_not_active", "Only an active business can transfer ownership.");
		}
		locks.lock("members", businessId);
		requireNoOpenOwnerLink(businessId);
		BusinessMember former = members.findActiveOwners(businessId)
			.stream()
			.findFirst()
			.orElseThrow(() -> ApiException.conflict("no_owner", "This business has no active owner to transfer from."));
		Role owner = roleService.ownerRole(businessId);
		IssuedInvitation issued = issue(
				new Draft(businessId, owner.getId(), Purpose.OWNERSHIP_TRANSFER, inviteeName, email, null), List.of(),
				adminId);
		transfers.save(new OwnershipTransfer(businessId, issued.invitation().id(), former.getId(), adminId,
				Instant.now(clock)));
		activity.record(businessId, "ownership_transfer.started", "invitation", issued.invitation().id(), null,
				Map.of("formerMemberId", former.getId()), reason);
		return issued;
	}

	/** The owner invites a manager or receptionist with a role and branches. */
	@Transactional
	public IssuedInvitation inviteStaff(UUID businessId, String inviteeName, String email, UUID roleId,
			List<UUID> branchIds) {
		AccessContext context = access.require(businessId, Permissions.STAFF_MANAGE);
		subscriptions.requireNewWorkAllowed(businessId);
		Role role = roleService.load(businessId, roleId);
		if (role.getKind() == Role.Kind.OWNER) {
			throw ApiException.invalidField("roleId", "Owners are invited by the Venora team.");
		}
		memberService.requireBranches(businessId, branchIds);
		requireSeat(businessId);
		return issue(new Draft(businessId, role.getId(), Purpose.STAFF, inviteeName, email, null), branchIds,
				context.userId());
	}

	// ----- The invited person

	/** What the invitation page shows before signing in. */
	@Transactional
	public InvitationPreview preview(String token) {
		Invitation invitation = invitations.findByTokenDigest(Tokens.digest(token)).orElseThrow(this::linkInvalid);
		expireIfDue(invitation, Instant.now(clock));
		var business = businesses.get(invitation.getBusinessId());
		Role role = roles.findById(invitation.getRoleId()).orElseThrow();
		List<String> branchNames = branches
			.byIds(invitationBranches.findByInvitationId(invitation.getId()).stream().map(InvitationBranch::getBranchId).toList())
			.values()
			.stream()
			.map(BranchService.BranchView::name)
			.sorted()
			.toList();
		boolean mine = CurrentUser.findId().map(id -> id.equals(invitation.getClaimedBy())).orElse(false);
		return new InvitationPreview(invitation.getId(), business.name(), role.getName(),
				role.getKind().name().toLowerCase(), branchNames, invitation.getInviteeName(),
				invitation.getPurpose().name().toLowerCase(), invitation.getStatus().name().toLowerCase(),
				invitation.getExpiresAt(), mine);
	}

	/**
	 * Claims the link for the signed-in person and asks for approval. Repeating it (a second tab) returns the same
	 * request. Grants no access.
	 */
	@Transactional
	public InvitationView accept(String token) {
		VenoraPrincipal me = CurrentUser.require();
		Instant now = Instant.now(clock);
		Invitation invitation = invitations.lockByTokenDigest(Tokens.digest(token)).orElseThrow(this::linkInvalid);
		if (me.userId().equals(invitation.getClaimedBy())) {
			return view(invitation);
		}
		expireIfDue(invitation, now);
		switch (invitation.getStatus()) {
			case PENDING -> {
			}
			case EXPIRED -> throw ApiException.unprocessable("invite_expired",
					"This link has expired. Ask the person who invited you for a new one.");
			case REVOKED -> throw ApiException.unprocessable("invite_revoked",
					"This link was cancelled or replaced. Ask the person who invited you for a new one.");
			default -> throw ApiException.conflict("invite_claimed", "Someone else already accepted this link.");
		}
		var existing = members.findByBusinessIdAndUserId(invitation.getBusinessId(), me.userId())
			.filter(BusinessMember::isActive);
		if (existing.isPresent() && invitation.getPurpose() != Purpose.OWNERSHIP_TRANSFER) {
			throw ApiException.conflict("already_member", "You are already a member of this business.");
		}
		invitation.claim(me.userId(), now);
		history.save(new InvitationEvent(invitation, me.userId(), Action.CLAIMED, null, now));
		activity.record(invitation.getBusinessId(), "invitation.claimed", "invitation", invitation.getId(), null,
				Map.of("claimedBy", me.userId()), null);
		return view(invitation);
	}

	// ----- The inviter's side

	/**
	 * Approves the person who claimed the link. Rechecks role, branches and seats, then creates the membership.
	 * Approving again returns the same result.
	 */
	@Transactional
	public InvitationView approve(UUID invitationId) {
		Invitation unlocked = invitations.findById(invitationId).orElseThrow(() -> ApiException.notFound("Invitation"));
		UUID deciderId = authorizeDecision(unlocked);
		locks.lock("members", unlocked.getBusinessId());
		Invitation invitation = invitations.lockById(invitationId).orElseThrow();
		if (invitation.getStatus() == Status.ACCEPTED) {
			return view(invitation);
		}
		if (invitation.getStatus() != Status.AWAITING_APPROVAL) {
			throw ApiException.conflict("invite_not_waiting", "Only a request waiting for approval can be approved.");
		}
		UUID businessId = invitation.getBusinessId();
		Role role = roles.findByIdAndBusinessId(invitation.getRoleId(), businessId).orElseThrow();
		List<UUID> branchIds = invitationBranches.findByInvitationId(invitation.getId())
			.stream()
			.map(InvitationBranch::getBranchId)
			.toList();
		if (invitation.getPurpose() == Purpose.STAFF) {
			subscriptions.requireNewWorkAllowed(businessId);
			branches.requireActive(businessId, branchIds, "branchIds");
			requireSeat(businessId);
		}
		Instant now = Instant.now(clock);
		BusinessMember member = join(invitation, role, branchIds, now);
		if (invitation.getPurpose() == Purpose.OWNERSHIP_TRANSFER) {
			transfers.findByInvitationId(invitation.getId()).ifPresent(transfer -> {
				members.findById(transfer.getFormerMemberId())
					.filter(former -> !former.getId().equals(member.getId()))
					.ifPresent(former -> former.deactivate(now));
				transfer.complete(now);
			});
		}
		invitation.approve(deciderId, member.getId(), now);
		history.save(new InvitationEvent(invitation, deciderId, Action.APPROVED, null, now));
		activity.record(businessId, "invitation.approved", "invitation", invitation.getId(), null,
				Map.of("memberId", member.getId(), "roleId", role.getId()), null);
		if (invitation.getPurpose().isOwner()) {
			events.publishEvent(new OwnerApproved(businessId, member.getUserId(), member.getId(),
					invitation.getPurpose().name().toLowerCase(), now));
		}
		events.publishEvent(new MemberJoined(businessId, member.getUserId(), member.getId(),
				role.getKind().name().toLowerCase(), now));
		return view(invitation);
	}

	/** Rejects the person who claimed the link. The invitation is revoked and the reason recorded. */
	@Transactional
	public InvitationView reject(UUID invitationId, String reason) {
		Invitation unlocked = invitations.findById(invitationId).orElseThrow(() -> ApiException.notFound("Invitation"));
		UUID deciderId = authorizeDecision(unlocked);
		Invitation invitation = invitations.lockById(invitationId).orElseThrow();
		if (invitation.getStatus() != Status.AWAITING_APPROVAL) {
			throw ApiException.conflict("invite_not_waiting", "Only a request waiting for approval can be rejected.");
		}
		Instant now = Instant.now(clock);
		invitation.revoke(deciderId, now);
		history.save(new InvitationEvent(invitation, deciderId, Action.REJECTED, reason, now));
		cancelTransfer(invitation);
		activity.record(invitation.getBusinessId(), "invitation.rejected", "invitation", invitation.getId(), null,
				Map.of("claimedBy", invitation.getClaimedBy()), reason);
		return view(invitation);
	}

	/** Replaces an unused or expired link with a new one. Nothing is sent; the inviter shares it. */
	@Transactional
	public IssuedInvitation resend(UUID invitationId) {
		Invitation unlocked = invitations.findById(invitationId).orElseThrow(() -> ApiException.notFound("Invitation"));
		UUID actorId = authorizeDecision(unlocked);
		locks.lock("members", unlocked.getBusinessId());
		Invitation old = invitations.lockById(invitationId).orElseThrow();
		Instant now = Instant.now(clock);
		expireIfDue(old, now);
		if (old.getStatus() == Status.AWAITING_APPROVAL) {
			throw ApiException.conflict("invite_claimed",
					"Someone already accepted this link. Approve or reject the request instead.");
		}
		if (old.getStatus() != Status.PENDING && old.getStatus() != Status.EXPIRED) {
			throw ApiException.conflict("invite_closed", "This invitation is closed. Create a new one.");
		}
		List<UUID> branchIds = invitationBranches.findByInvitationId(old.getId())
			.stream()
			.map(InvitationBranch::getBranchId)
			.toList();
		if (old.getPurpose() == Purpose.STAFF) {
			branches.requireActive(old.getBusinessId(), branchIds, "branchIds");
			requireSeat(old.getBusinessId());
		}
		if (old.getStatus() == Status.PENDING) {
			old.revoke(actorId, now);
		}
		history.save(new InvitationEvent(old, actorId, Action.REPLACED, null, now));
		invitations.flush();
		IssuedInvitation issued = issue(new Draft(old.getBusinessId(), old.getRoleId(), old.getPurpose(),
				old.getInviteeName(), old.getEmail(), old.getId()), branchIds, actorId);
		transfers.findByInvitationId(old.getId()).ifPresent(t -> {
			t.cancel();
			transfers.save(new OwnershipTransfer(old.getBusinessId(), issued.invitation().id(), t.getFormerMemberId(),
					actorId, now));
		});
		return issued;
	}

	@Transactional
	public InvitationView revoke(UUID invitationId, String reason) {
		Invitation unlocked = invitations.findById(invitationId).orElseThrow(() -> ApiException.notFound("Invitation"));
		UUID actorId = authorizeDecision(unlocked);
		Invitation invitation = invitations.lockById(invitationId).orElseThrow();
		if (!invitation.getStatus().isOpen()) {
			throw ApiException.conflict("invite_closed", "Only an open invitation can be cancelled.");
		}
		Instant now = Instant.now(clock);
		invitation.revoke(actorId, now);
		history.save(new InvitationEvent(invitation, actorId, Action.REVOKED, reason, now));
		cancelTransfer(invitation);
		activity.record(invitation.getBusinessId(), "invitation.revoked", "invitation", invitation.getId(), null, null,
				reason);
		return view(invitation);
	}

	// ----- Lists

	@Transactional
	public List<InvitationView> staffInvitations(UUID businessId) {
		access.require(businessId, Permissions.STAFF_MANAGE);
		return views(invitations.findByBusinessIdAndPurposeInOrderBySentAtDesc(businessId, List.of(Purpose.STAFF)));
	}

	/** Owner invitations for the platform admin, optionally only those with a decision to make. */
	@Transactional
	public List<InvitationView> ownerInvitations(UUID businessId, boolean openOnly) {
		CurrentUser.requirePlatformAdmin();
		List<Purpose> purposes = List.of(Purpose.FIRST_OWNER, Purpose.OWNERSHIP_TRANSFER);
		List<Invitation> found = businessId != null
				? invitations.findByBusinessIdAndPurposeInOrderBySentAtDesc(businessId, purposes)
				: invitations.findByPurposeInAndStatusInOrderBySentAtDesc(purposes,
						openOnly ? List.of(Status.PENDING, Status.AWAITING_APPROVAL) : List.of(Status.values()));
		return views(found);
	}

	@Transactional
	public List<InvitationEventView> historyOf(UUID invitationId) {
		Invitation invitation = invitations.findById(invitationId).orElseThrow(() -> ApiException.notFound("Invitation"));
		authorizeDecision(invitation);
		return history.findByInvitationIdOrderByOccurredAt(invitationId)
			.stream()
			.map(e -> new InvitationEventView(e.getAction().name().toLowerCase(), e.getActorId(), e.getReason(),
					e.getOccurredAt()))
			.toList();
	}

	/** Marks unclaimed links past their 24 hours as expired. Run by {@code InvitationExpiryJob}. */
	@Transactional
	public int expireDueLinks() {
		Instant now = Instant.now(clock);
		List<Invitation> due = invitations.findLinksToExpire(now);
		due.forEach(i -> expireIfDue(i, now));
		return due.size();
	}

	// ----- Internals

	private IssuedInvitation issue(Draft draft, List<UUID> branchIds, UUID actorId) {
		Instant now = Instant.now(clock);
		String token = Tokens.newToken();
		Invitation invitation = invitations.saveAndFlush(new Invitation(draft.businessId(), draft.roleId(),
				draft.purpose(), draft.inviteeName(), draft.email(), Tokens.digest(token), actorId, now,
				now.plus(properties.links().invitationTtl()), draft.replacesId()));
		branchIds.stream()
			.distinct()
			.forEach(b -> invitationBranches.save(new InvitationBranch(invitation.getBusinessId(), invitation.getId(), b)));
		history.save(new InvitationEvent(invitation, actorId, Action.CREATED, null, now));
		activity.record(invitation.getBusinessId(), "invitation.created", "invitation", invitation.getId(), null,
				Map.of("purpose", invitation.getPurpose().name().toLowerCase(), "roleId", invitation.getRoleId(),
						"branchIds", branchIds),
				null);
		return new IssuedInvitation(properties.web().baseUrl() + "/invite/" + token, view(invitation));
	}

	private BusinessMember join(Invitation invitation, Role role, List<UUID> branchIds, Instant now) {
		UUID businessId = invitation.getBusinessId();
		Optional<BusinessMember> existing = members.findByBusinessIdAndUserId(businessId, invitation.getClaimedBy());
		BusinessMember member;
		if (existing.isPresent()) {
			member = existing.get();
			if (member.isActive()) {
				member.changeRole(role.getId());
			}
			else {
				member.rejoin(role.getId(), now);
			}
			assignments.deleteByMemberId(member.getId());
			assignments.flush();
		}
		else {
			member = members.saveAndFlush(new BusinessMember(businessId, invitation.getClaimedBy(), role.getId(), now));
		}
		if (role.getKind() != Role.Kind.OWNER) {
			for (UUID branchId : branchIds) {
				assignments.save(new BranchAssignment(businessId, member.getId(), branchId));
			}
		}
		return member;
	}

	/** Owner links: platform admin. Staff links: someone in the business who manages staff. */
	private UUID authorizeDecision(Invitation invitation) {
		if (invitation.getPurpose().isOwner()) {
			return CurrentUser.requirePlatformAdmin().userId();
		}
		return access.require(invitation.getBusinessId(), Permissions.STAFF_MANAGE).userId();
	}

	private void requireSeat(UUID businessId) {
		PlanLimits limits = subscriptions.limitsFor(businessId);
		if (!PlanLimits.withinLimit(limits.staffSeats(), members.countActiveStaff(businessId))) {
			throw ApiException.conflict("no_seat", "All " + limits.staffSeats() + " staff seats on the "
					+ limits.planName() + " plan are taken. Free a seat or upgrade, then approve again.");
		}
	}

	private void requireNoOpenOwnerLink(UUID businessId) {
		if (invitations.findOpenOwnerInvitation(businessId).isPresent()) {
			throw ApiException.conflict("invite_open",
					"An owner link is already open. Replace it, or decide on the waiting request.");
		}
	}

	private void expireIfDue(Invitation invitation, Instant now) {
		if (invitation.isLinkExpired(now)) {
			invitation.expire();
			history.save(new InvitationEvent(invitation, null, Action.EXPIRED, null, now));
		}
	}

	private void cancelTransfer(Invitation invitation) {
		transfers.findByInvitationId(invitation.getId()).ifPresent(OwnershipTransfer::cancel);
	}

	private ApiException linkInvalid() {
		return ApiException.notFound("This invitation link");
	}

	private InvitationView view(Invitation invitation) {
		return views(List.of(invitation)).getFirst();
	}

	private List<InvitationView> views(List<Invitation> list) {
		if (list.isEmpty()) {
			return List.of();
		}
		Instant now = Instant.now(clock);
		list.forEach(i -> expireIfDue(i, now));
		Map<UUID, Role> roleById = new HashMap<>();
		roles.findAllById(list.stream().map(Invitation::getRoleId).distinct().toList())
			.forEach(r -> roleById.put(r.getId(), r));
		Map<UUID, List<UUID>> branchesById = new HashMap<>();
		invitationBranches.findByInvitationIdIn(list.stream().map(Invitation::getId).toList())
			.forEach(b -> branchesById.computeIfAbsent(b.getInvitationId(), k -> new ArrayList<>()).add(b.getBranchId()));
		var people = accounts
			.summaries(list.stream().map(Invitation::getClaimedBy).filter(java.util.Objects::nonNull).toList());
		return list.stream().map(i -> {
			Role role = roleById.get(i.getRoleId());
			var claimant = i.getClaimedBy() == null ? null : people.get(i.getClaimedBy());
			return new InvitationView(i.getId(), i.getBusinessId(), i.getPurpose().name().toLowerCase(),
					i.getStatus().name().toLowerCase(), i.getInviteeName(), i.getEmail(), role.getId(), role.getName(),
					role.getKind().name().toLowerCase(), Set.copyOf(branchesById.getOrDefault(i.getId(), List.of())),
					i.getSentAt(), i.getExpiresAt(),
					claimant == null ? null : new Claimant(claimant.id(), claimant.name(), claimant.email()),
					i.getClaimedAt(), i.getDecidedAt(), i.getAcceptedMemberId(), i.getRevokedAt(), i.getReplacesId());
		}).toList();
	}

	private record Draft(UUID businessId, UUID roleId, Purpose purpose, String inviteeName, String email,
			UUID replacesId) {
	}

	public record IssuedInvitation(String link, InvitationView invitation) {
	}

	public record Claimant(UUID userId, String name, String email) {
	}

	public record InvitationView(UUID id, UUID businessId, String purpose, String status, String inviteeName,
			String email, UUID roleId, String roleName, String roleKind, Set<UUID> branchIds, Instant sentAt,
			Instant expiresAt, Claimant claimedBy, Instant claimedAt, Instant decidedAt, UUID acceptedMemberId,
			Instant revokedAt, UUID replacesId) {
	}

	public record InvitationPreview(UUID id, String businessName, String roleName, String roleKind,
			List<String> branches, String inviteeName, String purpose, String status, Instant expiresAt,
			boolean claimedByYou) {
	}

	public record InvitationEventView(String action, UUID actorId, String reason, Instant occurredAt) {
	}

}
