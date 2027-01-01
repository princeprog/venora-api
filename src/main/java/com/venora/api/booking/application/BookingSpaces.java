package com.venora.api.booking.application;

import java.time.ZoneId;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.business.application.BranchService;
import com.venora.api.business.application.BranchService.BranchView;
import com.venora.api.business.application.BusinessService;
import com.venora.api.business.application.BusinessService.BusinessView;
import com.venora.api.shared.error.ApiException;
import com.venora.api.venue.application.SpaceService;
import com.venora.api.venue.application.SpaceService.SpaceView;

/**
 * Resolves a space for booking. Guests see only published spaces of a published venue; members of the business
 * (with calendar access at the branch) may also use unpublished ones, for walk-ins and the setup test.
 */
@Component
class BookingSpaces {

	private final SpaceService spaces;

	private final BranchService branches;

	private final BusinessService businesses;

	private final BusinessAccess access;

	BookingSpaces(SpaceService spaces, BranchService branches, BusinessService businesses, BusinessAccess access) {
		this.spaces = spaces;
		this.branches = branches;
		this.businesses = businesses;
		this.access = access;
	}

	/** For any caller: staff rules if the caller is a member at the branch, otherwise guest rules. */
	Ctx load(UUID spaceId) {
		SpaceView space = spaces.find(spaceId);
		BusinessView business = businesses.get(space.businessId());
		BranchView branch = branches.get(space.businessId(), space.branchId());
		boolean staff = isStaff(space);
		Ctx ctx = new Ctx(space, branch, business, staff);
		if (!business.active() || !branch.active() || !space.bookable()) {
			throw ApiException.notFound("Space");
		}
		if (!staff && !ctx.publiclyListed()) {
			throw ApiException.notFound("Space");
		}
		return ctx;
	}

	/** For internal callers that already checked access. */
	Ctx loadAsStaff(UUID spaceId) {
		SpaceView space = spaces.find(spaceId);
		Ctx ctx = new Ctx(space, branches.get(space.businessId(), space.branchId()), businesses.get(space.businessId()),
				true);
		if (!ctx.business().active() || !ctx.branch().active() || !space.bookable()) {
			throw ApiException.conflict("space_not_bookable", "This space is not taking bookings.");
		}
		return ctx;
	}

	/**
	 * For background work such as waiting-list offers: the space with staff rules, or empty when it is not taking
	 * bookings from guests now. Never throws for a space that exists.
	 */
	java.util.Optional<Ctx> findListed(UUID spaceId) {
		SpaceView space = spaces.find(spaceId);
		Ctx ctx = new Ctx(space, branches.get(space.businessId(), space.branchId()), businesses.get(space.businessId()),
				true);
		boolean open = ctx.business().active() && ctx.branch().active() && space.bookable() && ctx.publiclyListed();
		return open ? java.util.Optional.of(ctx) : java.util.Optional.empty();
	}

	private boolean isStaff(SpaceView space) {
		// No exceptions here: a failed check inside a transaction would mark it for rollback.
		return access.find(space.businessId())
			.filter(c -> c.has(Permissions.CALENDAR_VIEW) && c.canAccessBranch(space.branchId()))
			.isPresent();
	}

	record Ctx(SpaceView space, BranchView branch, BusinessView business, boolean staff) {

		ZoneId zone() {
			return branch.zone();
		}

		UUID businessId() {
			return business.id();
		}

		boolean publiclyListed() {
			return business.publishedAt() != null && space.publishedAt() != null;
		}

	}

}
