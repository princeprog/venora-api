package com.venora.api.business.application;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.application.AccessContext;
import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.billing.application.PlanLimits;
import com.venora.api.billing.application.SubscriptionService;
import com.venora.api.business.domain.Branch;
import com.venora.api.business.domain.BranchRepository;
import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.shared.error.ApiException;

/** Branches hold the physical inventory and local rules. Only the owner adds branches. */
@Service
public class BranchService {

	private final BranchRepository branches;

	private final BusinessAccess access;

	private final SubscriptionService subscriptions;

	private final ActivityRecorder activity;

	BranchService(BranchRepository branches, BusinessAccess access, SubscriptionService subscriptions,
			ActivityRecorder activity) {
		this.branches = branches;
		this.access = access;
		this.subscriptions = subscriptions;
		this.activity = activity;
	}

	@Transactional
	public BranchView create(UUID businessId, BranchInput input) {
		AccessContext context = access.require(businessId, Permissions.VENUE_MANAGE);
		if (!context.allBranches()) {
			throw ApiException.forbidden("Only the owner can add branches.");
		}
		subscriptions.requireNewWorkAllowed(businessId);
		PlanLimits limits = subscriptions.limitsFor(businessId);
		if (!PlanLimits.withinLimit(limits.branches(), branches.countByBusinessIdAndActiveTrue(businessId))) {
			throw ApiException.conflict("plan_limit",
					"Your " + limits.planName() + " plan allows " + limits.branches() + " branch(es). Upgrade to add more.");
		}
		validate(businessId, null, input);
		Branch branch = branches.saveAndFlush(
				new Branch(businessId, input.name(), input.address(), input.timeZone(), input.phone()));
		activity.record(businessId, "branch.created", "branch", branch.getId(), null, Map.of("name", branch.getName()),
				null);
		return BranchView.of(branch);
	}

	@Transactional
	public BranchView update(UUID businessId, UUID branchId, BranchInput input) {
		access.require(businessId, Permissions.VENUE_MANAGE, branchId);
		Branch branch = load(businessId, branchId);
		validate(businessId, branch, input);
		Map<String, Object> before = Map.of("name", branch.getName(), "address", branch.getAddress(), "timeZone",
				branch.getTimeZone());
		branch.update(input.name(), input.address(), input.timeZone(), input.phone());
		activity.record(businessId, "branch.updated", "branch", branchId, before,
				Map.of("name", branch.getName(), "address", branch.getAddress(), "timeZone", branch.getTimeZone()), null);
		return BranchView.of(branch);
	}

	/** Deactivating keeps history; an inactive branch takes no new bookings. */
	@Transactional
	public BranchView setActive(UUID businessId, UUID branchId, boolean active, String reason) {
		AccessContext context = access.require(businessId, Permissions.VENUE_MANAGE, branchId);
		if (!context.allBranches()) {
			throw ApiException.forbidden("Only the owner can open or close branches.");
		}
		Branch branch = load(businessId, branchId);
		if (active && !branch.isActive()) {
			PlanLimits limits = subscriptions.limitsFor(businessId);
			if (!PlanLimits.withinLimit(limits.branches(), branches.countByBusinessIdAndActiveTrue(businessId))) {
				throw ApiException.conflict("plan_limit", "Your plan's branch limit is reached.");
			}
		}
		branch.setActive(active);
		activity.record(businessId, active ? "branch.activated" : "branch.deactivated", "branch", branchId, null, null,
				reason);
		return BranchView.of(branch);
	}

	/** Branches the signed-in member can see. */
	@Transactional(readOnly = true)
	public List<BranchView> list(UUID businessId) {
		AccessContext context = access.requireRead(businessId, Permissions.CALENDAR_VIEW);
		return branches.findByBusinessIdOrderByName(businessId)
			.stream()
			.filter(b -> context.canAccessBranch(b.getId()))
			.map(BranchView::of)
			.toList();
	}

	// Queries for other modules. Callers check access themselves.

	@Transactional(readOnly = true)
	public BranchView get(UUID businessId, UUID branchId) {
		return BranchView.of(load(businessId, branchId));
	}

	@Transactional(readOnly = true)
	public List<BranchView> all(UUID businessId) {
		return branches.findByBusinessIdOrderByName(businessId).stream().map(BranchView::of).toList();
	}

	/** Fails with a field error unless every id is an active branch of this business. */
	@Transactional(readOnly = true)
	public List<BranchView> requireActive(UUID businessId, Collection<UUID> ids, String field) {
		Set<UUID> wanted = Set.copyOf(ids);
		List<Branch> found = branches.findByBusinessIdAndIdIn(businessId, wanted);
		if (found.size() != wanted.size() || found.stream().anyMatch(b -> !b.isActive())) {
			throw ApiException.invalidField(field, "Choose active branches of this business.");
		}
		return found.stream().map(BranchView::of).toList();
	}

	@Transactional(readOnly = true)
	public Map<UUID, BranchView> byIds(Collection<UUID> ids) {
		Map<UUID, BranchView> result = new java.util.HashMap<>();
		branches.findAllById(ids).forEach(b -> result.put(b.getId(), BranchView.of(b)));
		return result;
	}

	private void validate(UUID businessId, Branch existing, BranchInput input) {
		try {
			ZoneId.of(input.timeZone());
		}
		catch (DateTimeException | NullPointerException ex) {
			throw ApiException.invalidField("timeZone", "Use a time zone name such as Asia/Manila.");
		}
		boolean renamed = existing == null || !existing.getName().equalsIgnoreCase(input.name().strip());
		if (renamed && branches.existsByBusinessIdAndNameIgnoreCase(businessId, input.name().strip())) {
			throw ApiException.invalidField("name", "Another branch already has this name.");
		}
	}

	private Branch load(UUID businessId, UUID branchId) {
		return branches.findByIdAndBusinessId(branchId, businessId).orElseThrow(() -> ApiException.notFound("Branch"));
	}

	public record BranchInput(String name, String address, String timeZone, String phone) {
	}

	public record BranchView(UUID id, UUID businessId, String name, String address, String timeZone, String phone,
			boolean active) {

		static BranchView of(Branch b) {
			return new BranchView(b.getId(), b.getBusinessId(), b.getName(), b.getAddress(), b.getTimeZone(),
					b.getPhone(), b.isActive());
		}

		public ZoneId zone() {
			return ZoneId.of(timeZone);
		}

	}

}
