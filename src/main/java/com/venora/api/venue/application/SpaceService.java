package com.venora.api.venue.application;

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
import org.springframework.web.multipart.MultipartFile;

import com.venora.api.access.application.AccessContext;
import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.billing.application.PlanLimits;
import com.venora.api.billing.application.SubscriptionService;
import com.venora.api.business.application.BranchService;
import com.venora.api.business.application.BusinessService;
import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.storage.FileStorage;
import com.venora.api.shared.storage.UploadedFiles;
import com.venora.api.venue.domain.Amenity;
import com.venora.api.venue.domain.AmenityRepository;
import com.venora.api.venue.domain.Resource;
import com.venora.api.venue.domain.ResourceRepository;
import com.venora.api.venue.domain.Space;
import com.venora.api.venue.domain.SpaceAmenity;
import com.venora.api.venue.domain.SpaceAmenityRepository;
import com.venora.api.venue.domain.SpaceCategory;
import com.venora.api.venue.domain.SpaceCategoryRepository;
import com.venora.api.venue.domain.SpaceImage;
import com.venora.api.venue.domain.SpaceImageRepository;
import com.venora.api.venue.domain.SpaceRepository;
import com.venora.api.venue.domain.SpaceResource;
import com.venora.api.venue.domain.SpaceResourceRepository;

/**
 * Spaces are what guests book. Each maps to the physical sections it occupies; a new space gets a section of its own
 * unless shared sections are chosen.
 */
@Service
public class SpaceService {

	private static final long MAX_IMAGE_BYTES = 5L * 1024 * 1024;

	private static final int MAX_IMAGES = 10;

	private final SpaceRepository spaces;

	private final SpaceCategoryRepository categories;

	private final AmenityRepository amenities;

	private final SpaceAmenityRepository spaceAmenities;

	private final ResourceRepository resources;

	private final SpaceResourceRepository spaceResources;

	private final SpaceImageRepository images;

	private final BusinessAccess access;

	private final BranchService branches;

	private final BusinessService businesses;

	private final SubscriptionService subscriptions;

	private final FileStorage storage;

	private final ActivityRecorder activity;

	private final Clock clock;

	SpaceService(SpaceRepository spaces, SpaceCategoryRepository categories, AmenityRepository amenities,
			SpaceAmenityRepository spaceAmenities, ResourceRepository resources, SpaceResourceRepository spaceResources,
			SpaceImageRepository images, BusinessAccess access, BranchService branches, BusinessService businesses,
			SubscriptionService subscriptions, FileStorage storage, ActivityRecorder activity, Clock clock) {
		this.spaces = spaces;
		this.categories = categories;
		this.amenities = amenities;
		this.spaceAmenities = spaceAmenities;
		this.resources = resources;
		this.spaceResources = spaceResources;
		this.images = images;
		this.access = access;
		this.branches = branches;
		this.businesses = businesses;
		this.subscriptions = subscriptions;
		this.storage = storage;
		this.activity = activity;
		this.clock = clock;
	}

	// ----- Categories and amenities

	@Transactional(readOnly = true)
	public List<CategoryView> categories(UUID businessId) {
		access.requireRead(businessId, Permissions.CALENDAR_VIEW);
		return categories.findByBusinessIdOrderByName(businessId).stream().map(CategoryView::of).toList();
	}

	@Transactional
	public CategoryView createCategory(UUID businessId, String name, String sport, String description) {
		access.require(businessId, Permissions.VENUE_MANAGE);
		if (categories.findByBusinessIdAndNameIgnoreCase(businessId, name.strip()).isPresent()) {
			throw ApiException.invalidField("name", "A category with this name exists.");
		}
		return CategoryView.of(categories.save(new SpaceCategory(businessId, name, sport, description)));
	}

	@Transactional(readOnly = true)
	public List<AmenityView> amenities(UUID businessId) {
		access.requireRead(businessId, Permissions.CALENDAR_VIEW);
		return amenities.findByBusinessIdOrderByName(businessId)
			.stream()
			.map(a -> new AmenityView(a.getId(), a.getName()))
			.toList();
	}

	@Transactional
	public AmenityView createAmenity(UUID businessId, String name) {
		access.require(businessId, Permissions.VENUE_MANAGE);
		if (amenities.existsByBusinessIdAndNameIgnoreCase(businessId, name.strip())) {
			throw ApiException.invalidField("name", "An amenity with this name exists.");
		}
		Amenity amenity = amenities.save(new Amenity(businessId, name));
		return new AmenityView(amenity.getId(), amenity.getName());
	}

	// ----- Spaces

	@Transactional
	public SpaceView create(UUID businessId, SpaceInput input) {
		access.require(businessId, Permissions.VENUE_MANAGE, input.branchId());
		subscriptions.requireNewWorkAllowed(businessId);
		PlanLimits limits = subscriptions.limitsFor(businessId);
		if (!PlanLimits.withinLimit(limits.spaces(), spaces.countCurrent(businessId))) {
			throw ApiException.conflict("plan_limit", "Your " + limits.planName() + " plan allows " + limits.spaces()
					+ " bookable spaces. Upgrade or archive a space to add another.");
		}
		branches.requireActive(businessId, List.of(input.branchId()), "branchId");
		if (spaces.existsByBranchIdAndNameIgnoreCase(input.branchId(), input.name().strip())) {
			throw ApiException.invalidField("name", "Another space in this branch has this name.");
		}
		UUID categoryId = categoryId(businessId, input);
		Space space = spaces.saveAndFlush(new Space(businessId, input.branchId(), categoryId, input.name(),
				input.description(), input.capacity(), input.baseHourly()));
		List<UUID> sections = input.resourceIds();
		if (sections == null || sections.isEmpty()) {
			String sectionName = resources.existsByBranchIdAndNameIgnoreCase(input.branchId(), space.getName())
					? space.getName() + " section" : space.getName();
			Resource own = resources.saveAndFlush(
					new Resource(businessId, input.branchId(), sectionName, Resource.Kind.SECTION, null));
			sections = List.of(own.getId());
		}
		mapSections(space, sections);
		setAmenities(space, input.amenityIds());
		activity.record(businessId, "space.created", "space", space.getId(), null,
				Map.of("name", space.getName(), "baseHourly", space.getBaseHourly()), null);
		return view(space);
	}

	@Transactional
	public SpaceView update(UUID businessId, UUID spaceId, SpaceInput input) {
		Space space = load(businessId, spaceId);
		access.require(businessId, Permissions.VENUE_MANAGE, space.getBranchId());
		if (!space.getName().equalsIgnoreCase(input.name().strip())
				&& spaces.existsByBranchIdAndNameIgnoreCase(space.getBranchId(), input.name().strip())) {
			throw ApiException.invalidField("name", "Another space in this branch has this name.");
		}
		Map<String, Object> before = Map.of("name", space.getName(), "baseHourly", space.getBaseHourly(), "capacity",
				space.getCapacity());
		space.update(categoryId(businessId, input), input.name(), input.description(), input.capacity(),
				input.baseHourly());
		if (input.resourceIds() != null && !input.resourceIds().isEmpty()) {
			mapSections(space, input.resourceIds());
		}
		if (input.amenityIds() != null) {
			setAmenities(space, input.amenityIds());
		}
		activity.record(businessId, "space.updated", "space", spaceId, before,
				Map.of("name", space.getName(), "baseHourly", space.getBaseHourly(), "capacity", space.getCapacity()),
				null);
		return view(space);
	}

	/** Archive instead of deleting so past bookings keep their reference. */
	@Transactional
	public SpaceView changeStatus(UUID businessId, UUID spaceId, String status, String reason) {
		Space space = load(businessId, spaceId);
		access.require(businessId, Permissions.VENUE_MANAGE, space.getBranchId());
		Space.Status next = switch (status == null ? "" : status) {
			case "active" -> Space.Status.ACTIVE;
			case "inactive" -> Space.Status.INACTIVE;
			case "archived" -> Space.Status.ARCHIVED;
			default -> throw ApiException.invalidField("status", "Choose active, inactive or archived.");
		};
		if (next == Space.Status.ACTIVE && space.getStatus() == Space.Status.ARCHIVED) {
			PlanLimits limits = subscriptions.limitsFor(businessId);
			if (!PlanLimits.withinLimit(limits.spaces(), spaces.countCurrent(businessId))) {
				throw ApiException.conflict("plan_limit", "Your plan's space limit is reached.");
			}
		}
		String before = space.getStatus().name().toLowerCase();
		space.changeStatus(next);
		activity.record(businessId, "space.status_changed", "space", spaceId, Map.of("status", before),
				Map.of("status", status), reason);
		return view(space);
	}

	@Transactional(readOnly = true)
	public List<SpaceView> list(UUID businessId, UUID branchId) {
		AccessContext context = access.requireRead(businessId, Permissions.CALENDAR_VIEW);
		List<Space> found = branchId == null ? spaces.findByBusinessIdOrderByName(businessId)
				: spaces.findByBranchIdOrderByName(branchId)
					.stream()
					.filter(s -> s.getBusinessId().equals(businessId))
					.toList();
		return views(found.stream().filter(s -> context.canAccessBranch(s.getBranchId())).toList());
	}

	@Transactional(readOnly = true)
	public SpaceView get(UUID businessId, UUID spaceId) {
		Space space = load(businessId, spaceId);
		access.requireRead(businessId, Permissions.CALENDAR_VIEW, space.getBranchId());
		return view(space);
	}

	// ----- Sections (resources)

	@Transactional(readOnly = true)
	public List<ResourceView> resources(UUID businessId, UUID branchId) {
		access.requireRead(businessId, Permissions.CALENDAR_VIEW, branchId);
		return resources.findByBranchIdOrderByName(branchId)
			.stream()
			.filter(r -> r.getBusinessId().equals(businessId))
			.map(ResourceView::of)
			.toList();
	}

	@Transactional
	public ResourceView createResource(UUID businessId, UUID branchId, String name, String kind, UUID memberId) {
		access.require(businessId, Permissions.VENUE_MANAGE, branchId);
		branches.requireActive(businessId, List.of(branchId), "branchId");
		Resource.Kind resourceKind = switch (kind == null ? "" : kind) {
			case "section" -> Resource.Kind.SECTION;
			case "equipment" -> Resource.Kind.EQUIPMENT;
			case "staff" -> Resource.Kind.STAFF;
			default -> throw ApiException.invalidField("kind", "Choose section, equipment or staff.");
		};
		if ((resourceKind == Resource.Kind.STAFF) != (memberId != null)) {
			throw ApiException.invalidField("memberId", "Staff resources need a team member; others must not have one.");
		}
		if (resources.existsByBranchIdAndNameIgnoreCase(branchId, name.strip())) {
			throw ApiException.invalidField("name", "Another resource in this branch has this name.");
		}
		Resource resource = resources.save(new Resource(businessId, branchId, name, resourceKind, memberId));
		activity.record(businessId, "resource.created", "resource", resource.getId(), null,
				Map.of("name", resource.getName(), "kind", kind), null);
		return ResourceView.of(resource);
	}

	@Transactional
	public ResourceView updateResource(UUID businessId, UUID resourceId, String name, boolean active) {
		Resource resource = resources.findByIdAndBusinessId(resourceId, businessId)
			.orElseThrow(() -> ApiException.notFound("Resource"));
		access.require(businessId, Permissions.VENUE_MANAGE, resource.getBranchId());
		resource.rename(name);
		resource.changeStatus(active ? Resource.Status.ACTIVE : Resource.Status.INACTIVE);
		activity.record(businessId, "resource.updated", "resource", resourceId, null,
				Map.of("name", name, "active", active), null);
		return ResourceView.of(resource);
	}

	// ----- Photos

	@Transactional
	public ImageView addImage(UUID businessId, UUID spaceId, MultipartFile file, String altText) {
		Space space = load(businessId, spaceId);
		access.require(businessId, Permissions.VENUE_MANAGE, space.getBranchId());
		long count = images.countBySpaceId(spaceId);
		if (count >= MAX_IMAGES) {
			throw ApiException.conflict("too_many_images", "A space can have up to " + MAX_IMAGES + " photos.");
		}
		UploadedFiles.Checked checked = UploadedFiles.check(file, UploadedFiles.IMAGES, MAX_IMAGE_BYTES, "file");
		String key = "space-images/" + businessId + "/" + spaceId + "/" + UUID.randomUUID() + "." + checked.extension();
		storage.write(key, checked.bytes());
		SpaceImage image = images.save(new SpaceImage(businessId, spaceId, key,
				altText == null || altText.isBlank() ? space.getName() : altText.strip(), (int) count,
				checked.mimeType()));
		return ImageView.of(image);
	}

	@Transactional
	public List<ImageView> reorderImages(UUID businessId, UUID spaceId, List<UUID> imageIds) {
		Space space = load(businessId, spaceId);
		access.require(businessId, Permissions.VENUE_MANAGE, space.getBranchId());
		List<SpaceImage> current = images.findBySpaceIdOrderBySortOrder(spaceId);
		if (current.size() != imageIds.size()
				|| !current.stream().map(SpaceImage::getId).collect(java.util.stream.Collectors.toSet())
					.equals(Set.copyOf(imageIds))) {
			throw ApiException.invalidField("imageIds", "List every photo of this space exactly once.");
		}
		Map<UUID, SpaceImage> byId = new HashMap<>();
		current.forEach(i -> byId.put(i.getId(), i));
		for (int i = 0; i < imageIds.size(); i++) {
			byId.get(imageIds.get(i)).moveTo(i);
		}
		return images.findBySpaceIdOrderBySortOrder(spaceId).stream().map(ImageView::of).toList();
	}

	@Transactional
	public void removeImage(UUID businessId, UUID spaceId, UUID imageId) {
		Space space = load(businessId, spaceId);
		access.require(businessId, Permissions.VENUE_MANAGE, space.getBranchId());
		SpaceImage image = images.findByIdAndBusinessId(imageId, businessId)
			.filter(i -> i.getSpaceId().equals(spaceId))
			.orElseThrow(() -> ApiException.notFound("Photo"));
		images.delete(image);
		images.flush();
		int order = 0;
		for (SpaceImage remaining : images.findBySpaceIdOrderBySortOrder(spaceId)) {
			remaining.moveTo(order++);
		}
		storage.delete(image.getStorageKey());
	}

	/** Bytes of a photo: public once the space and venue are published, otherwise for members only. */
	@Transactional(readOnly = true)
	public ImageContent imageContent(UUID imageId) {
		SpaceImage image = images.findById(imageId).orElseThrow(() -> ApiException.notFound("Photo"));
		Space space = spaces.findById(image.getSpaceId()).orElseThrow();
		boolean isPublic = space.getPublishedAt() != null
				&& businesses.get(space.getBusinessId()).publishedAt() != null;
		if (!isPublic) {
			access.requireRead(space.getBusinessId(), Permissions.CALENDAR_VIEW);
		}
		return new ImageContent(storage.read(image.getStorageKey()), image.getMimeType(), isPublic);
	}

	// ----- Queries for other modules (callers check access)

	@Transactional(readOnly = true)
	public SpaceView find(UUID spaceId) {
		return view(spaces.findById(spaceId).orElseThrow(() -> ApiException.notFound("Space")));
	}

	@Transactional(readOnly = true)
	public Map<UUID, SpaceView> findAll(java.util.Collection<UUID> ids) {
		Map<UUID, SpaceView> result = new HashMap<>();
		views(spaces.findAllById(ids)).forEach(v -> result.put(v.id(), v));
		return result;
	}

	@Transactional(readOnly = true)
	public List<SpaceView> allInBusiness(UUID businessId) {
		return views(spaces.findByBusinessIdOrderByName(businessId));
	}

	/** Spaces that share at least one section with this one, including itself. */
	@Transactional(readOnly = true)
	public List<UUID> spacesSharingSections(UUID spaceId) {
		List<UUID> sections = spaceResources.findBySpaceId(spaceId).stream().map(SpaceResource::getResourceId).toList();
		return spaceResources.findByResourceIdIn(sections).stream().map(SpaceResource::getSpaceId).distinct().toList();
	}

	// ----- Internals

	private UUID categoryId(UUID businessId, SpaceInput input) {
		if (input.categoryId() != null) {
			return categories.findByIdAndBusinessId(input.categoryId(), businessId)
				.orElseThrow(() -> ApiException.invalidField("categoryId", "Choose a category of this business."))
				.getId();
		}
		String name = input.categoryName() == null || input.categoryName().isBlank() ? "Courts"
				: input.categoryName().strip();
		return categories.findByBusinessIdAndNameIgnoreCase(businessId, name)
			.orElseGet(() -> categories.saveAndFlush(new SpaceCategory(businessId, name, input.sport(), null)))
			.getId();
	}

	private void mapSections(Space space, List<UUID> resourceIds) {
		List<Resource> found = resources.findByBusinessIdAndIdIn(space.getBusinessId(), Set.copyOf(resourceIds));
		if (found.size() != Set.copyOf(resourceIds).size() || found.stream()
			.anyMatch(r -> !r.getBranchId().equals(space.getBranchId()) || r.getKind() != Resource.Kind.SECTION)) {
			throw ApiException.invalidField("resourceIds", "Choose sections in the same branch.");
		}
		spaceResources.deleteBySpaceId(space.getId());
		spaceResources.flush();
		found.forEach(r -> spaceResources.save(new SpaceResource(space.getBusinessId(), space.getId(), r.getId())));
	}

	private void setAmenities(Space space, List<UUID> amenityIds) {
		spaceAmenities.deleteBySpaceId(space.getId());
		spaceAmenities.flush();
		if (amenityIds == null || amenityIds.isEmpty()) {
			return;
		}
		List<Amenity> found = amenities.findByBusinessIdAndIdIn(space.getBusinessId(), Set.copyOf(amenityIds));
		if (found.size() != Set.copyOf(amenityIds).size()) {
			throw ApiException.invalidField("amenityIds", "Choose amenities of this business.");
		}
		found.forEach(a -> spaceAmenities.save(new SpaceAmenity(space.getBusinessId(), space.getId(), a.getId())));
	}

	private Space load(UUID businessId, UUID spaceId) {
		return spaces.findByIdAndBusinessId(spaceId, businessId).orElseThrow(() -> ApiException.notFound("Space"));
	}

	SpaceView view(Space space) {
		return views(List.of(space)).getFirst();
	}

	private List<SpaceView> views(List<Space> list) {
		if (list.isEmpty()) {
			return List.of();
		}
		List<UUID> ids = list.stream().map(Space::getId).toList();
		Map<UUID, List<UUID>> sections = new HashMap<>();
		spaceResources.findBySpaceIdIn(ids)
			.forEach(sr -> sections.computeIfAbsent(sr.getSpaceId(), k -> new ArrayList<>()).add(sr.getResourceId()));
		Map<UUID, List<UUID>> amenityIds = new HashMap<>();
		spaceAmenities.findBySpaceIdIn(ids)
			.forEach(sa -> amenityIds.computeIfAbsent(sa.getSpaceId(), k -> new ArrayList<>()).add(sa.getAmenityId()));
		Map<UUID, List<ImageView>> photos = new HashMap<>();
		images.findBySpaceIdInOrderBySortOrder(ids)
			.forEach(i -> photos.computeIfAbsent(i.getSpaceId(), k -> new ArrayList<>()).add(ImageView.of(i)));
		Map<UUID, SpaceCategory> cats = new HashMap<>();
		categories.findAllById(list.stream().map(Space::getCategoryId).distinct().toList())
			.forEach(c -> cats.put(c.getId(), c));
		return list.stream().map(s -> {
			SpaceCategory category = cats.get(s.getCategoryId());
			return new SpaceView(s.getId(), s.getBusinessId(), s.getBranchId(), s.getCategoryId(), category.getName(),
					category.getSport(), s.getName(), s.getDescription(), s.getCapacity(), s.getBaseHourly(),
					s.getStatus().name().toLowerCase(), s.getPublishedAt(), sections.getOrDefault(s.getId(), List.of()),
					amenityIds.getOrDefault(s.getId(), List.of()), photos.getOrDefault(s.getId(), List.of()));
		}).toList();
	}

	public record SpaceInput(UUID branchId, UUID categoryId, String categoryName, String sport, String name,
			String description, int capacity, long baseHourly, List<UUID> resourceIds, List<UUID> amenityIds) {
	}

	/** @param baseHourly centavos per hour */
	public record SpaceView(UUID id, UUID businessId, UUID branchId, UUID categoryId, String categoryName, String sport,
			String name, String description, int capacity, long baseHourly, String status, Instant publishedAt,
			List<UUID> resourceIds, List<UUID> amenityIds, List<ImageView> images) {

		public boolean bookable() {
			return "active".equals(status);
		}

	}

	public record CategoryView(UUID id, String name, String sport, String description) {

		static CategoryView of(SpaceCategory c) {
			return new CategoryView(c.getId(), c.getName(), c.getSport(), c.getDescription());
		}

	}

	public record AmenityView(UUID id, String name) {
	}

	public record ResourceView(UUID id, UUID branchId, String name, String kind, String status, UUID memberId) {

		static ResourceView of(Resource r) {
			return new ResourceView(r.getId(), r.getBranchId(), r.getName(), r.getKind().name().toLowerCase(),
					r.getStatus().name().toLowerCase(), r.getMemberId());
		}

	}

	public record ImageView(UUID id, String url, String altText, int sortOrder) {

		static ImageView of(SpaceImage i) {
			return new ImageView(i.getId(), "/api/v1/space-images/" + i.getId(), i.getAltText(), i.getSortOrder());
		}

	}

	public record ImageContent(byte[] bytes, String mimeType, boolean isPublic) {
	}

}
