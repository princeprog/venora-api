package com.venora.api.venue.application;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.business.application.BranchService;
import com.venora.api.business.application.BranchService.BranchView;
import com.venora.api.business.application.BusinessService;
import com.venora.api.business.application.BusinessService.BusinessView;
import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.shared.error.ApiException;
import com.venora.api.venue.application.SpaceService.SpaceView;
import com.venora.api.venue.domain.BookingPolicyRepository;
import com.venora.api.venue.domain.Space;
import com.venora.api.venue.domain.SpaceRepository;
import com.venora.api.venue.domain.SpaceResourceRepository;

/**
 * The owner's path to a live booking page: profile and payment instructions, branches and spaces, hours, prices and
 * policies, a test booking, then publish. The page stays private until then.
 */
@Service
public class SetupService {

	private final SpaceRepository spaces;

	private final SpaceResourceRepository spaceResources;

	private final BookingPolicyRepository policies;

	private final ScheduleService schedule;

	private final PricingService pricing;

	private final SpaceService spaceService;

	private final BusinessService businesses;

	private final BranchService branches;

	private final BusinessAccess access;

	private final ActivityRecorder activity;

	private final List<SetupStep> steps;

	private final Clock clock;

	SetupService(SpaceRepository spaces, SpaceResourceRepository spaceResources, BookingPolicyRepository policies,
			ScheduleService schedule, PricingService pricing, SpaceService spaceService, BusinessService businesses,
			BranchService branches, BusinessAccess access, ActivityRecorder activity, List<SetupStep> steps,
			Clock clock) {
		this.spaces = spaces;
		this.spaceResources = spaceResources;
		this.policies = policies;
		this.schedule = schedule;
		this.pricing = pricing;
		this.spaceService = spaceService;
		this.businesses = businesses;
		this.branches = branches;
		this.access = access;
		this.activity = activity;
		this.steps = steps;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public Checklist checklist(UUID businessId) {
		access.require(businessId, Permissions.VENUE_MANAGE);
		BusinessView business = businesses.get(businessId);
		List<BranchView> activeBranches = branches.all(businessId).stream().filter(BranchView::active).toList();
		List<Space> active = spaces.findByBusinessIdOrderByName(businessId)
			.stream()
			.filter(Space::isBookable)
			.filter(s -> activeBranches.stream().anyMatch(b -> b.id().equals(s.getBranchId())))
			.toList();
		List<Item> items = new ArrayList<>();
		items.add(new Item("profile", "Venue profile and booking page address", hasContact(business), true, null));
		items.add(new Item("paymentInstructions", "Payment instructions for guests",
				business.paymentInstructions() != null && !business.paymentInstructions().isEmpty(), true, null));
		items.add(new Item("branch", "At least one active branch", !activeBranches.isEmpty(), true, null));
		items.add(new Item("space", "At least one active space", !active.isEmpty(), true, null));
		items.add(spaceItem("hours", "Opening hours for every active space", active,
				s -> schedule.hasHours(s.getId(), s.getBranchId())));
		items.add(spaceItem("prices", "A price for every active space", active, s -> pricing.hasPrice(s.getId())));
		items.add(spaceItem("policies", "Booking rules for every active space", active,
				s -> hasPolicy(s, zoneOf(activeBranches, s))));
		for (SetupStep step : steps) {
			items.add(new Item(step.key(), step.label(), step.done(businessId), step.required(), null));
		}
		boolean spacePublished = active.stream().anyMatch(s -> s.getPublishedAt() != null);
		items.add(new Item("publishedSpace", "At least one space shown on the booking page", spacePublished, true,
				null));
		boolean ready = items.stream().allMatch(i -> i.done() || !i.required());
		return new Checklist(businessId, business.slug(), business.publishedAt() != null, ready, items);
	}

	/** Shows or hides one space on the booking page. Showing needs hours, a price, rules and a section. */
	@Transactional
	public SpaceView publishSpace(UUID businessId, UUID spaceId, boolean published) {
		Space space = spaces.findByIdAndBusinessId(spaceId, businessId)
			.orElseThrow(() -> ApiException.notFound("Space"));
		access.require(businessId, Permissions.VENUE_MANAGE, space.getBranchId());
		if (published) {
			List<String> missing = missingForSpace(space);
			if (!missing.isEmpty()) {
				throw new ApiException(org.springframework.http.HttpStatus.CONFLICT, "space_not_ready",
						"Finish this space before showing it: " + String.join(", ", missing) + ".",
						Map.of("missing", missing));
			}
			space.publish(clock.instant());
		}
		else {
			space.unpublish();
		}
		activity.record(businessId, published ? "space.published" : "space.unpublished", "space", spaceId, null, null,
				null);
		return spaceService.view(space);
	}

	/** Publishes or hides the booking page. Publishing needs every required checklist item. */
	@Transactional
	public Checklist publishVenue(UUID businessId, boolean published) {
		if (published) {
			Checklist current = checklist(businessId);
			List<String> missing = current.items()
				.stream()
				.filter(i -> i.required() && !i.done())
				.map(Item::key)
				.toList();
			if (!missing.isEmpty()) {
				throw new ApiException(org.springframework.http.HttpStatus.CONFLICT, "setup_incomplete",
						"Finish setup before publishing.", Map.of("missing", missing));
			}
		}
		businesses.publish(businessId, published);
		return checklist(businessId);
	}

	List<String> missingForSpace(Space space) {
		List<String> missing = new ArrayList<>();
		BranchView branch = branches.get(space.getBusinessId(), space.getBranchId());
		if (!space.isBookable()) {
			missing.add("active status");
		}
		if (!branch.active()) {
			missing.add("an active branch");
		}
		if (spaceResources.findBySpaceId(space.getId()).isEmpty()) {
			missing.add("a court section");
		}
		if (!schedule.hasHours(space.getId(), space.getBranchId())) {
			missing.add("opening hours");
		}
		if (!pricing.hasPrice(space.getId())) {
			missing.add("a price");
		}
		if (!hasPolicy(space, branch.zone())) {
			missing.add("booking rules");
		}
		return missing;
	}

	private boolean hasPolicy(Space space, java.time.ZoneId zone) {
		LocalDate today = LocalDate.now(clock.withZone(zone));
		return policies.findEffective(space.getId(), today).isPresent();
	}

	private static java.time.ZoneId zoneOf(List<BranchView> list, Space space) {
		return list.stream().filter(b -> b.id().equals(space.getBranchId())).findFirst().orElseThrow().zone();
	}

	private static boolean hasContact(BusinessView business) {
		Map<String, Object> contact = business.contact();
		return contact != null && contact.values().stream().anyMatch(v -> v != null && !v.toString().isBlank());
	}

	private static Item spaceItem(String key, String label, List<Space> active,
			java.util.function.Predicate<Space> test) {
		List<String> missing = active.stream().filter(test.negate()).map(Space::getName).toList();
		return new Item(key, label, !active.isEmpty() && missing.isEmpty(), true,
				missing.isEmpty() ? null : "Missing for " + String.join(", ", missing));
	}

	public record Checklist(UUID businessId, String slug, boolean published, boolean readyToPublish,
			List<Item> items) {
	}

	public record Item(String key, String label, boolean done, boolean required, String detail) {
	}

}
