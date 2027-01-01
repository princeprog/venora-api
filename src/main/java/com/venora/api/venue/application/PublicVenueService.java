package com.venora.api.venue.application;

import java.time.Clock;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.business.application.BranchService;
import com.venora.api.business.application.BranchService.BranchView;
import com.venora.api.business.application.BusinessService;
import com.venora.api.business.application.BusinessService.BusinessView;
import com.venora.api.shared.error.ApiException;
import com.venora.api.venue.application.ExtraService.ExtraView;
import com.venora.api.venue.application.PolicyService.PolicyView;
import com.venora.api.venue.application.ScheduleService.HoursView;
import com.venora.api.venue.application.SpaceService.ImageView;
import com.venora.api.venue.application.SpaceService.SpaceView;
import com.venora.api.venue.domain.Amenity;
import com.venora.api.venue.domain.AmenityRepository;

/**
 * The public booking page. Only a published, active business with published spaces in active branches is shown, and
 * nothing about customers or staff leaves this service.
 */
@Service
public class PublicVenueService {

	private final BusinessService businesses;

	private final BranchService branches;

	private final SpaceService spaces;

	private final ScheduleService schedule;

	private final PolicyService policies;

	private final ExtraService extras;

	private final AmenityRepository amenities;

	private final BrandingService branding;

	private final Clock clock;

	PublicVenueService(BusinessService businesses, BranchService branches, SpaceService spaces,
			ScheduleService schedule, PolicyService policies, ExtraService extras, AmenityRepository amenities,
			BrandingService branding, Clock clock) {
		this.businesses = businesses;
		this.branches = branches;
		this.spaces = spaces;
		this.schedule = schedule;
		this.policies = policies;
		this.extras = extras;
		this.amenities = amenities;
		this.branding = branding;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public VenuePage venue(String slug) {
		BusinessView business = publishedBusiness(slug);
		List<BranchView> open = branches.all(business.id()).stream().filter(BranchView::active).toList();
		Map<UUID, String> amenityNames = new HashMap<>();
		amenities.findByBusinessIdOrderByName(business.id()).forEach(a -> amenityNames.put(a.getId(), a.getName()));
		List<SpaceView> shown = spaces.allInBusiness(business.id())
			.stream()
			.filter(s -> s.bookable() && s.publishedAt() != null)
			.filter(s -> open.stream().anyMatch(b -> b.id().equals(s.branchId())))
			.toList();
		List<PublicBranch> branchPages = open.stream()
			.filter(b -> shown.stream().anyMatch(s -> s.branchId().equals(b.id())))
			.map(b -> {
				LocalDate today = LocalDate.now(clock.withZone(b.zone()));
				List<PublicSpace> branchSpaces = shown.stream()
					.filter(s -> s.branchId().equals(b.id()))
					.map(s -> new PublicSpace(s.id(), s.name(), s.description(), s.categoryName(), s.sport(),
							s.capacity(), s.baseHourly(),
							s.amenityIds().stream().map(amenityNames::get).sorted().toList(), s.images(),
							policies.effective(s.id(), today).map(PublicPolicy::of).orElse(null)))
					.toList();
				List<PublicExtra> offered = extras.offered(b.id()).stream().map(PublicExtra::of).toList();
				return new PublicBranch(b.id(), b.name(), b.address(), b.timeZone(), b.phone(),
						schedule.publicBranchHours(b.id(), today), branchSpaces, offered);
			})
			.toList();
		return new VenuePage(business.name(), business.slug(), business.type(), business.shownLogoUrl(),
				business.contact(), business.paymentInstructions(), branchPages, branding.forPublicPage(business));
	}

	/** The published business behind a booking page, or 404 when the page is private. */
	@Transactional(readOnly = true)
	public BusinessView publishedBusiness(String slug) {
		return businesses.findBySlug(slug)
			.filter(b -> b.active() && b.publishedAt() != null)
			.orElseThrow(() -> ApiException.notFound("Venue"));
	}

	/** {@code branding} is set only while the plan includes custom branding. */
	public record VenuePage(String name, String slug, String type, String logoUrl, Map<String, Object> contact,
			Map<String, Object> paymentInstructions, List<PublicBranch> branches,
			BrandingService.PublicBranding branding) {
	}

	public record PublicBranch(UUID id, String name, String address, String timeZone, String phone,
			List<HoursView> hours, List<PublicSpace> spaces, List<PublicExtra> extras) {
	}

	/** @param baseHourly centavos per hour */
	public record PublicSpace(UUID id, String name, String description, String category, String sport, int capacity,
			long baseHourly, List<String> amenities, List<ImageView> images, PublicPolicy policy) {
	}

	public record PublicPolicy(int intervalMin, int minDurationMin, int maxDurationMin, int noticeMin, int holdMin,
			int depositBps, int cancelMin, Map<String, Object> terms) {

		static PublicPolicy of(PolicyView p) {
			return new PublicPolicy(p.intervalMin(), p.minDurationMin(), p.maxDurationMin(), p.noticeMin(),
					p.holdMin(), p.depositBps(), p.cancelMin(), p.terms());
		}

	}

	public record PublicExtra(UUID id, String name, String kind, long price, boolean depositEligible) {

		static PublicExtra of(ExtraView e) {
			return new PublicExtra(e.id(), e.name(), e.kind(), e.price(), e.depositEligible());
		}

	}

}
