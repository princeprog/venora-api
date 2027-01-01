package com.venora.api.venue.application;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.business.application.BranchService;
import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.shared.error.ApiException;
import com.venora.api.venue.domain.AdditionalService;
import com.venora.api.venue.domain.AdditionalServiceRepository;
import com.venora.api.venue.domain.Resource;
import com.venora.api.venue.domain.ResourceRepository;
import com.venora.api.venue.domain.ServiceResource;
import com.venora.api.venue.domain.ServiceResourceRepository;

/** Extras a guest can add to a booking: rentals, consumables and services, optionally tied to resources. */
@Service
public class ExtraService {

	private final AdditionalServiceRepository extras;

	private final ServiceResourceRepository links;

	private final ResourceRepository resources;

	private final BusinessAccess access;

	private final BranchService branches;

	private final ActivityRecorder activity;

	ExtraService(AdditionalServiceRepository extras, ServiceResourceRepository links, ResourceRepository resources,
			BusinessAccess access, BranchService branches, ActivityRecorder activity) {
		this.extras = extras;
		this.links = links;
		this.resources = resources;
		this.access = access;
		this.branches = branches;
		this.activity = activity;
	}

	@Transactional
	public ExtraView create(UUID businessId, UUID branchId, ExtraInput in) {
		access.require(businessId, Permissions.VENUE_MANAGE, branchId);
		branches.get(businessId, branchId);
		validate(in);
		AdditionalService.Kind kind = kind(in.kind());
		if (extras.existsByBranchIdAndNameIgnoreCase(branchId, in.name().strip())) {
			throw ApiException.invalidField("name", "This branch already has an extra with that name.");
		}
		AdditionalService extra = extras.saveAndFlush(new AdditionalService(businessId, branchId, in.name(), kind,
				in.price(), in.unitsRequired(), in.depositEligible()));
		link(extra, in.resourceIds());
		activity.record(businessId, "extra.created", "additional_service", extra.getId(), null,
				Map.of("name", extra.getName(), "price", extra.getPrice()), null);
		return view(extra);
	}

	@Transactional
	public ExtraView update(UUID businessId, UUID extraId, ExtraInput in) {
		AdditionalService extra = load(businessId, extraId);
		access.require(businessId, Permissions.VENUE_MANAGE, extra.getBranchId());
		validate(in);
		Map<String, Object> before = Map.of("name", extra.getName(), "price", extra.getPrice());
		extra.update(in.name(), in.price(), in.unitsRequired(), in.depositEligible());
		link(extra, in.resourceIds());
		activity.record(businessId, "extra.updated", "additional_service", extraId, before,
				Map.of("name", extra.getName(), "price", extra.getPrice()), null);
		return view(extra);
	}

	@Transactional
	public ExtraView setActive(UUID businessId, UUID extraId, boolean active, String reason) {
		AdditionalService extra = load(businessId, extraId);
		access.require(businessId, Permissions.VENUE_MANAGE, extra.getBranchId());
		extra.setActive(active);
		activity.record(businessId, active ? "extra.activated" : "extra.deactivated", "additional_service", extraId,
				null, null, reason);
		return view(extra);
	}

	@Transactional(readOnly = true)
	public List<ExtraView> list(UUID businessId, UUID branchId) {
		access.requireRead(businessId, Permissions.CALENDAR_VIEW, branchId);
		return views(extras.findByBranchIdOrderByName(branchId));
	}

	/** Active extras of a branch, for the booking page. */
	@Transactional(readOnly = true)
	public List<ExtraView> offered(UUID branchId) {
		return views(extras.findByBranchIdOrderByName(branchId).stream().filter(AdditionalService::isActive).toList());
	}

	/** For quotes; callers check access. */
	@Transactional(readOnly = true)
	public Map<UUID, ExtraView> findAll(UUID businessId, Collection<UUID> ids) {
		Map<UUID, ExtraView> result = new HashMap<>();
		views(extras.findByBusinessIdAndIdIn(businessId, ids)).forEach(v -> result.put(v.id(), v));
		return result;
	}

	private void link(AdditionalService extra, List<UUID> resourceIds) {
		links.deleteByServiceId(extra.getId());
		links.flush();
		if (resourceIds == null || resourceIds.isEmpty()) {
			return;
		}
		Set<UUID> ids = Set.copyOf(resourceIds);
		List<Resource> found = resources.findByBusinessIdAndIdIn(extra.getBusinessId(), ids);
		if (found.size() != ids.size() || found.stream()
			.anyMatch(r -> !r.getBranchId().equals(extra.getBranchId()) || r.getKind() == Resource.Kind.SECTION)) {
			throw ApiException.invalidField("resourceIds", "Choose equipment or staff in the same branch.");
		}
		found.forEach(r -> links.save(new ServiceResource(extra.getBusinessId(), extra.getId(), r.getId())));
	}

	private static void validate(ExtraInput in) {
		if (in.name() == null || in.name().isBlank()) {
			throw ApiException.invalidField("name", "Name the extra.");
		}
		if (in.price() < 0) {
			throw ApiException.invalidField("price", "The price cannot be negative.");
		}
		if (in.unitsRequired() < 1) {
			throw ApiException.invalidField("unitsRequired", "Use 1 or more.");
		}
	}

	private static AdditionalService.Kind kind(String kind) {
		try {
			return AdditionalService.Kind.valueOf(kind.toUpperCase());
		}
		catch (RuntimeException ex) {
			throw ApiException.invalidField("kind", "Choose rental, consumable or service.");
		}
	}

	private AdditionalService load(UUID businessId, UUID extraId) {
		return extras.findByIdAndBusinessId(extraId, businessId).orElseThrow(() -> ApiException.notFound("Extra"));
	}

	private ExtraView view(AdditionalService extra) {
		return views(List.of(extra)).getFirst();
	}

	private List<ExtraView> views(List<AdditionalService> list) {
		Map<UUID, List<UUID>> linked = new HashMap<>();
		if (!list.isEmpty()) {
			links.findByServiceIdIn(list.stream().map(AdditionalService::getId).toList())
				.forEach(l -> linked.computeIfAbsent(l.getServiceId(), k -> new ArrayList<>()).add(l.getResourceId()));
		}
		return list.stream()
			.map(e -> new ExtraView(e.getId(), e.getBranchId(), e.getName(), e.getKind().name().toLowerCase(),
					e.getPrice(), e.getUnitsRequired(), e.isDepositEligible(), e.isActive(),
					linked.getOrDefault(e.getId(), List.of()), e.getStockOnHand()))
			.toList();
	}

	/** @param price centavos */
	public record ExtraInput(String name, String kind, long price, int unitsRequired, boolean depositEligible,
			List<UUID> resourceIds) {
	}

	/** {@code stockOnHand} is null unless the venue counts this consumable's stock. */
	public record ExtraView(UUID id, UUID branchId, String name, String kind, long price, int unitsRequired,
			boolean depositEligible, boolean active, List<UUID> resourceIds, Integer stockOnHand) {
	}

}
