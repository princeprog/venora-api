package com.venora.api.business.application;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.application.AccessEvents.OwnerApproved;
import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.billing.application.PlanService;
import com.venora.api.business.application.BusinessEvents.BusinessActivated;
import com.venora.api.business.application.BusinessEvents.BusinessCreated;
import com.venora.api.business.domain.Business;
import com.venora.api.business.domain.BusinessRepository;
import com.venora.api.business.domain.DemoRequest;
import com.venora.api.business.domain.DemoRequestRepository;
import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.security.CurrentUser;

/** Only the platform admin creates businesses. A new business stays pending until its first owner is approved. */
@Service
public class BusinessService {

	private final BusinessRepository businesses;

	private final DemoRequestRepository demoRequests;

	private final PlanService plans;

	private final ActivityRecorder activity;

	private final ApplicationEventPublisher events;

	private final BusinessAccess access;

	private final Clock clock;

	BusinessService(BusinessRepository businesses, DemoRequestRepository demoRequests, PlanService plans,
			ActivityRecorder activity, ApplicationEventPublisher events, BusinessAccess access, Clock clock) {
		this.businesses = businesses;
		this.demoRequests = demoRequests;
		this.plans = plans;
		this.activity = activity;
		this.events = events;
		this.access = access;
		this.clock = clock;
	}

	@Transactional
	public BusinessView create(CreateBusiness command) {
		UUID adminId = CurrentUser.requirePlatformAdmin().userId();
		String slug = Slugs.normalize(command.slug());
		if (businesses.existsBySlug(slug)) {
			throw ApiException.conflict("slug_taken", "Another venue already uses this booking page address.");
		}
		var plan = plans.current(command.planCode(), "monthly");
		Business business = businesses.saveAndFlush(new Business(adminId, plan.id(), command.name(), slug,
				command.type(), command.ownerEmail(), Business.Cycle.MONTHLY));
		if (command.demoRequestId() != null) {
			DemoRequest lead = demoRequests.findById(command.demoRequestId())
				.orElseThrow(() -> ApiException.notFound("Demo request"));
			if (!lead.isOpen()) {
				throw ApiException.conflict("demo_request_closed", "This demo request was already converted or declined.");
			}
			lead.convert(business.getId(), adminId, Instant.now(clock));
		}
		activity.record(business.getId(), "business.created", "business", business.getId(), null,
				Map.of("name", business.getName(), "slug", slug, "plan", plan.code()), null);
		events.publishEvent(new BusinessCreated(business.getId()));
		return BusinessView.of(business);
	}

	@Transactional(readOnly = true)
	public List<BusinessView> search(String query) {
		String q = query == null ? "" : query.strip().toLowerCase(java.util.Locale.ROOT);
		return businesses.search(q).stream().map(BusinessView::of).toList();
	}

	@Transactional(readOnly = true)
	public BusinessView get(UUID businessId) {
		return BusinessView.of(load(businessId));
	}

	@Transactional(readOnly = true)
	public java.util.Optional<BusinessView> findBySlug(String slug) {
		return businesses.findBySlug(slug).map(BusinessView::of);
	}

	@Transactional(readOnly = true)
	public Map<UUID, BusinessView> getAll(java.util.Collection<UUID> ids) {
		Map<UUID, BusinessView> result = new java.util.HashMap<>();
		businesses.findAllById(ids).forEach(b -> result.put(b.getId(), BusinessView.of(b)));
		return result;
	}

	/** The owner edits the venue profile shown on the booking page. */
	@Transactional
	public BusinessView updateProfile(UUID businessId, UpdateProfile command) {
		requireOwnerSetup(businessId);
		Business business = load(businessId);
		Map<String, Object> before = Map.of("name", business.getName(), "type", business.getType());
		business.updateProfile(command.name(), command.type(), command.contact(), command.paymentInstructions(),
				command.logoUrl());
		activity.record(businessId, "business.profile_updated", "business", businessId, before,
				Map.of("name", business.getName(), "type", business.getType()), null);
		return BusinessView.of(business);
	}

	/**
	 * Saves the booking page's brand color and welcome text. The caller ({@code venue.application.BrandingService})
	 * checks access and the plan.
	 */
	@Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
	public BusinessView applyBranding(UUID businessId, String brandColor, String welcomeText) {
		Business business = load(businessId);
		Map<String, Object> before = new java.util.LinkedHashMap<>();
		before.put("brandColor", business.getBrandColor());
		before.put("welcomeText", business.getWelcomeText());
		business.brand(brandColor, welcomeText);
		Map<String, Object> after = new java.util.LinkedHashMap<>();
		after.put("brandColor", brandColor);
		after.put("welcomeText", welcomeText);
		if (!before.equals(after)) {
			activity.record(businessId, "business.branding_updated", "business", businessId, before, after, null);
		}
		return BusinessView.of(business);
	}

	/** Points the business at a stored logo, or none. Returns the previous storage key. Callers check access. */
	@Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
	public String replaceLogo(UUID businessId, String key, String type) {
		Business business = load(businessId);
		String previous = business.replaceLogo(key, type);
		activity.record(businessId, key == null ? "business.logo_removed" : "business.logo_uploaded", "business",
				businessId, null, null, null);
		return previous;
	}

	/** The stored logo file of a business, if one was uploaded. Callers decide who may see it. */
	@Transactional(readOnly = true)
	public java.util.Optional<LogoFile> logoFile(UUID businessId) {
		return businesses.findById(businessId)
			.filter(b -> b.getLogoKey() != null)
			.map(b -> new LogoFile(b.getLogoKey(), b.getLogoType()));
	}

	/** Called by setup after it checked that the venue is ready. */
	@Transactional
	public BusinessView publish(UUID businessId, boolean published) {
		requireOwnerSetup(businessId);
		Business business = load(businessId);
		if (business.getState() != Business.State.ACTIVE) {
			throw ApiException.conflict("business_not_active", "Only an active business can publish its booking page.");
		}
		if (published) {
			business.publish(Instant.now(clock));
		}
		else {
			business.unpublish();
		}
		activity.record(businessId, published ? "business.published" : "business.unpublished", "business", businessId,
				null, null, null);
		return BusinessView.of(business);
	}

	/** Approving the first owner activates the business once. Later approvals change nothing. */
	@EventListener
	void onOwnerApproved(OwnerApproved event) {
		Business business = load(event.businessId());
		if (business.activate(event.at())) {
			activity.record(business.getId(), "business.activated", "business", business.getId(), null, null, null);
			events.publishEvent(new BusinessActivated(business.getId(), business.getInitialPlanId(), event.at()));
		}
	}

	/** Members who can see the business. */
	@Transactional(readOnly = true)
	public BusinessView getForMember(UUID businessId) {
		access.requireRead(businessId, Permissions.CALENDAR_VIEW);
		return get(businessId);
	}

	private void requireOwnerSetup(UUID businessId) {
		if (!access.require(businessId, Permissions.VENUE_MANAGE).allBranches()) {
			throw ApiException.forbidden("Only the owner can change the venue profile.");
		}
	}

	private Business load(UUID businessId) {
		return businesses.findById(businessId).orElseThrow(() -> ApiException.notFound("Business"));
	}

	public record LogoFile(String key, String mimeType) {
	}

	public record CreateBusiness(String name, String slug, String type, String ownerName, String ownerEmail,
			String planCode, UUID demoRequestId) {
	}

	public record UpdateProfile(String name, String type, Map<String, Object> contact,
			Map<String, Object> paymentInstructions, String logoUrl) {
	}

	public record BusinessView(UUID id, String name, String slug, String type, String ownerEmail, String state,
			UUID initialPlanId, Instant activatedAt, Instant publishedAt, String logoUrl, Map<String, Object> contact,
			Map<String, Object> paymentInstructions, Instant createdAt, String brandColor, String welcomeText,
			String uploadedLogoUrl) {

		static BusinessView of(Business b) {
			return new BusinessView(b.getId(), b.getName(), b.getSlug(), b.getType(), b.getOwnerEmail(),
					b.getState().name().toLowerCase(), b.getInitialPlanId(), b.getActivatedAt(), b.getPublishedAt(),
					b.getLogoUrl(), b.getContact(), b.getPaymentInstructions(), b.getCreatedAt(), b.getBrandColor(),
					b.getWelcomeText(), logoPath(b));
		}

		/** The uploaded logo's public path; the key's file name changes with each upload, so caches stay right. */
		private static String logoPath(Business b) {
			if (b.getLogoKey() == null) {
				return null;
			}
			String file = b.getLogoKey().substring(b.getLogoKey().lastIndexOf('/') + 1);
			return "/api/v1/venues/" + b.getSlug() + "/logo?v=" + file.substring(0, Math.min(8, file.length()));
		}

		/** The logo the booking page shows: an uploaded one first, else the profile's link. */
		public String shownLogoUrl() {
			return uploadedLogoUrl != null ? uploadedLogoUrl : logoUrl;
		}

		public boolean active() {
			return "active".equals(state);
		}

	}

}
