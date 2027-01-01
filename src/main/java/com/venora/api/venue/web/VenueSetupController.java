package com.venora.api.venue.web;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.venora.api.venue.application.ExtraService;
import com.venora.api.venue.application.ExtraService.ExtraInput;
import com.venora.api.venue.application.ExtraService.ExtraView;
import com.venora.api.venue.application.PolicyService;
import com.venora.api.venue.application.PolicyService.PolicyView;
import com.venora.api.venue.application.PricingService;
import com.venora.api.venue.application.PricingService.PriceBreakdown;
import com.venora.api.venue.application.PricingService.RuleInput;
import com.venora.api.venue.application.PricingService.RuleView;
import com.venora.api.venue.application.ScheduleService;
import com.venora.api.venue.application.ScheduleService.ExceptionInput;
import com.venora.api.venue.application.ScheduleService.ExceptionView;
import com.venora.api.venue.application.ScheduleService.HoursView;
import com.venora.api.venue.application.ScheduleService.Period;
import com.venora.api.venue.application.SetupService;
import com.venora.api.venue.application.SetupService.Checklist;
import com.venora.api.venue.application.SpaceService;
import com.venora.api.venue.application.SpaceService.AmenityView;
import com.venora.api.venue.application.SpaceService.CategoryView;
import com.venora.api.venue.application.SpaceService.ImageView;
import com.venora.api.venue.application.SpaceService.ResourceView;
import com.venora.api.venue.application.SpaceService.SpaceInput;
import com.venora.api.venue.application.SpaceService.SpaceView;
import com.venora.api.venue.domain.BookingPolicy.Rules;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/** Venue setup for owners and managers: spaces, sections, hours, rules, prices, extras and publishing. */
@Tag(name = "Venue setup")
@RestController
@RequestMapping("/api/v1/businesses/{businessId}")
class VenueSetupController {

	private final SpaceService spaces;

	private final ScheduleService schedule;

	private final PolicyService policies;

	private final PricingService pricing;

	private final ExtraService extras;

	private final SetupService setup;

	VenueSetupController(SpaceService spaces, ScheduleService schedule, PolicyService policies, PricingService pricing,
			ExtraService extras, SetupService setup) {
		this.spaces = spaces;
		this.schedule = schedule;
		this.policies = policies;
		this.pricing = pricing;
		this.extras = extras;
		this.setup = setup;
	}

	// ----- Setup checklist and publishing

	@GetMapping("/setup")
	Checklist checklist(@PathVariable UUID businessId) {
		return setup.checklist(businessId);
	}

	@PostMapping("/publish")
	Checklist publish(@PathVariable UUID businessId, @Valid @RequestBody PublishRequest request) {
		return setup.publishVenue(businessId, request.published());
	}

	// ----- Categories and amenities

	@GetMapping("/space-categories")
	List<CategoryView> categories(@PathVariable UUID businessId) {
		return spaces.categories(businessId);
	}

	@PostMapping("/space-categories")
	@ResponseStatus(HttpStatus.CREATED)
	CategoryView createCategory(@PathVariable UUID businessId, @Valid @RequestBody CategoryRequest request) {
		return spaces.createCategory(businessId, request.name(), request.sport(), request.description());
	}

	@GetMapping("/amenities")
	List<AmenityView> amenities(@PathVariable UUID businessId) {
		return spaces.amenities(businessId);
	}

	@PostMapping("/amenities")
	@ResponseStatus(HttpStatus.CREATED)
	AmenityView createAmenity(@PathVariable UUID businessId, @Valid @RequestBody NameRequest request) {
		return spaces.createAmenity(businessId, request.name());
	}

	// ----- Spaces

	@GetMapping("/spaces")
	List<SpaceView> spaces(@PathVariable UUID businessId, @RequestParam(required = false) UUID branchId) {
		return spaces.list(businessId, branchId);
	}

	@PostMapping("/spaces")
	@ResponseStatus(HttpStatus.CREATED)
	SpaceView createSpace(@PathVariable UUID businessId, @Valid @RequestBody SpaceRequest request) {
		return spaces.create(businessId, request.toInput());
	}

	@GetMapping("/spaces/{spaceId}")
	SpaceView space(@PathVariable UUID businessId, @PathVariable UUID spaceId) {
		return spaces.get(businessId, spaceId);
	}

	@PutMapping("/spaces/{spaceId}")
	SpaceView updateSpace(@PathVariable UUID businessId, @PathVariable UUID spaceId,
			@Valid @RequestBody SpaceRequest request) {
		return spaces.update(businessId, spaceId, request.toInput());
	}

	@PostMapping("/spaces/{spaceId}/status")
	SpaceView changeSpaceStatus(@PathVariable UUID businessId, @PathVariable UUID spaceId,
			@Valid @RequestBody SpaceStatusRequest request) {
		return spaces.changeStatus(businessId, spaceId, request.status(), request.reason());
	}

	@PostMapping("/spaces/{spaceId}/publish")
	SpaceView publishSpace(@PathVariable UUID businessId, @PathVariable UUID spaceId,
			@Valid @RequestBody PublishRequest request) {
		return setup.publishSpace(businessId, spaceId, request.published());
	}

	@PostMapping(path = "/spaces/{spaceId}/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@ResponseStatus(HttpStatus.CREATED)
	ImageView addImage(@PathVariable UUID businessId, @PathVariable UUID spaceId, @RequestPart("file") MultipartFile file,
			@RequestParam(required = false) @Size(max = 200) String altText) {
		return spaces.addImage(businessId, spaceId, file, altText);
	}

	@PutMapping("/spaces/{spaceId}/images/order")
	List<ImageView> reorderImages(@PathVariable UUID businessId, @PathVariable UUID spaceId,
			@Valid @RequestBody ImageOrderRequest request) {
		return spaces.reorderImages(businessId, spaceId, request.imageIds());
	}

	@DeleteMapping("/spaces/{spaceId}/images/{imageId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void removeImage(@PathVariable UUID businessId, @PathVariable UUID spaceId, @PathVariable UUID imageId) {
		spaces.removeImage(businessId, spaceId, imageId);
	}

	// ----- Resources (sections, equipment, staff)

	@GetMapping("/branches/{branchId}/resources")
	List<ResourceView> resources(@PathVariable UUID businessId, @PathVariable UUID branchId) {
		return spaces.resources(businessId, branchId);
	}

	@PostMapping("/branches/{branchId}/resources")
	@ResponseStatus(HttpStatus.CREATED)
	ResourceView createResource(@PathVariable UUID businessId, @PathVariable UUID branchId,
			@Valid @RequestBody ResourceRequest request) {
		return spaces.createResource(businessId, branchId, request.name(), request.kind(), request.memberId());
	}

	@PutMapping("/resources/{resourceId}")
	ResourceView updateResource(@PathVariable UUID businessId, @PathVariable UUID resourceId,
			@Valid @RequestBody ResourceUpdateRequest request) {
		return spaces.updateResource(businessId, resourceId, request.name(), request.active());
	}

	// ----- Hours and exceptions

	@GetMapping("/branches/{branchId}/hours")
	List<HoursView> branchHours(@PathVariable UUID businessId, @PathVariable UUID branchId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate on) {
		return schedule.branchHours(businessId, branchId, on);
	}

	@PutMapping("/branches/{branchId}/hours")
	List<HoursView> setBranchHours(@PathVariable UUID businessId, @PathVariable UUID branchId,
			@Valid @RequestBody HoursRequest request) {
		return schedule.setBranchHours(businessId, branchId, request.effectiveFrom(), request.toPeriods());
	}

	@GetMapping("/spaces/{spaceId}/hours")
	List<HoursView> spaceHours(@PathVariable UUID businessId, @PathVariable UUID spaceId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate on) {
		return schedule.spaceHours(businessId, spaceId, on);
	}

	@PutMapping("/spaces/{spaceId}/hours")
	List<HoursView> setSpaceHours(@PathVariable UUID businessId, @PathVariable UUID spaceId,
			@Valid @RequestBody HoursRequest request) {
		return schedule.setSpaceHours(businessId, spaceId, request.effectiveFrom(), request.toPeriods());
	}

	@GetMapping("/branches/{branchId}/exceptions")
	List<ExceptionView> exceptions(@PathVariable UUID businessId, @PathVariable UUID branchId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		return schedule.exceptions(businessId, branchId, from, to);
	}

	@PostMapping("/branches/{branchId}/exceptions")
	@ResponseStatus(HttpStatus.CREATED)
	ExceptionView addException(@PathVariable UUID businessId, @PathVariable UUID branchId,
			@Valid @RequestBody ExceptionRequest request) {
		return schedule.addException(businessId, branchId, new ExceptionInput(request.spaceId(), request.localDate(),
				request.closed(), request.opens(), request.closes(), request.reason()));
	}

	@PostMapping("/calendar-exceptions/{exceptionId}/deactivate")
	ExceptionView deactivateException(@PathVariable UUID businessId, @PathVariable UUID exceptionId,
			@Valid @RequestBody ReasonRequest request) {
		return schedule.deactivateException(businessId, exceptionId, request.reason());
	}

	// ----- Booking rules

	@GetMapping("/spaces/{spaceId}/policies")
	List<PolicyView> policies(@PathVariable UUID businessId, @PathVariable UUID spaceId) {
		return policies.versions(businessId, spaceId);
	}

	@PostMapping("/spaces/{spaceId}/policies")
	@ResponseStatus(HttpStatus.CREATED)
	PolicyView addPolicy(@PathVariable UUID businessId, @PathVariable UUID spaceId,
			@Valid @RequestBody PolicyRequest request) {
		return policies.addVersion(businessId, spaceId, request.startDate(), request.toRules());
	}

	// ----- Prices

	@GetMapping("/spaces/{spaceId}/pricing-rules")
	List<RuleView> pricingRules(@PathVariable UUID businessId, @PathVariable UUID spaceId) {
		return pricing.list(businessId, spaceId);
	}

	@PostMapping("/spaces/{spaceId}/pricing-rules")
	@ResponseStatus(HttpStatus.CREATED)
	RuleView addPricingRule(@PathVariable UUID businessId, @PathVariable UUID spaceId,
			@Valid @RequestBody PricingRuleRequest request) {
		return pricing.create(businessId, spaceId, request.toInput());
	}

	@PostMapping("/pricing-rules/{ruleId}/end")
	RuleView endPricingRule(@PathVariable UUID businessId, @PathVariable UUID ruleId,
			@Valid @RequestBody EndRuleRequest request) {
		return pricing.end(businessId, ruleId, request.lastDay(), request.reason());
	}

	@GetMapping("/spaces/{spaceId}/price")
	PriceBreakdown previewPrice(@PathVariable UUID businessId, @PathVariable UUID spaceId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime startsAt,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime endsAt) {
		return pricing.preview(businessId, spaceId, startsAt, endsAt);
	}

	// ----- Extras

	@GetMapping("/branches/{branchId}/extras")
	List<ExtraView> extras(@PathVariable UUID businessId, @PathVariable UUID branchId) {
		return extras.list(businessId, branchId);
	}

	@PostMapping("/branches/{branchId}/extras")
	@ResponseStatus(HttpStatus.CREATED)
	ExtraView createExtra(@PathVariable UUID businessId, @PathVariable UUID branchId,
			@Valid @RequestBody ExtraRequest request) {
		return extras.create(businessId, branchId, request.toInput());
	}

	@PutMapping("/extras/{extraId}")
	ExtraView updateExtra(@PathVariable UUID businessId, @PathVariable UUID extraId,
			@Valid @RequestBody ExtraRequest request) {
		return extras.update(businessId, extraId, request.toInput());
	}

	@PostMapping("/extras/{extraId}/status")
	ExtraView setExtraActive(@PathVariable UUID businessId, @PathVariable UUID extraId,
			@Valid @RequestBody ActiveRequest request) {
		return extras.setActive(businessId, extraId, request.active(), request.reason());
	}

	// ----- Requests

	record PublishRequest(@NotNull Boolean published) {
	}

	record NameRequest(@NotBlank @Size(max = 80) String name) {
	}

	record ReasonRequest(@Size(max = 500) String reason) {
	}

	record ActiveRequest(@NotNull Boolean active, @Size(max = 500) String reason) {
	}

	record CategoryRequest(@NotBlank @Size(max = 80) String name, @Size(max = 40) String sport,
			@Size(max = 500) String description) {
	}

	/** @param baseHourly centavos per hour */
	record SpaceRequest(@NotNull UUID branchId, UUID categoryId, @Size(max = 80) String categoryName,
			@Size(max = 40) String sport, @NotBlank @Size(max = 80) String name, @Size(max = 2000) String description,
			@Min(1) @Max(1000) int capacity, @PositiveOrZero long baseHourly, List<UUID> resourceIds,
			List<UUID> amenityIds) {

		SpaceInput toInput() {
			return new SpaceInput(branchId, categoryId, categoryName, sport, name, description, capacity, baseHourly,
					resourceIds, amenityIds);
		}

	}

	record SpaceStatusRequest(@NotBlank String status, @Size(max = 500) String reason) {
	}

	record ImageOrderRequest(@NotNull List<UUID> imageIds) {
	}

	record ResourceRequest(@NotBlank @Size(max = 80) String name, @NotBlank String kind, UUID memberId) {
	}

	record ResourceUpdateRequest(@NotBlank @Size(max = 80) String name, @NotNull Boolean active) {
	}

	record PeriodRequest(@Min(1) @Max(7) int weekday, @NotNull LocalTime opens, @NotNull LocalTime closes) {
	}

	record HoursRequest(@NotNull LocalDate effectiveFrom, @NotNull @Size(max = 50) List<@Valid PeriodRequest> periods) {

		List<Period> toPeriods() {
			return periods.stream().map(p -> new Period(p.weekday(), p.opens(), p.closes())).toList();
		}

	}

	record ExceptionRequest(UUID spaceId, @NotNull LocalDate localDate, boolean closed, LocalTime opens,
			LocalTime closes, @NotBlank @Size(max = 200) String reason) {
	}

	record PolicyRequest(@NotNull LocalDate startDate, @Min(5) @Max(240) int intervalMin, @Min(5) int minDurationMin,
			@Min(5) int maxDurationMin, @Min(0) int noticeMin, @Min(0) @Max(240) int bufferMin,
			@Min(1) @Max(1440) int holdMin, @Min(0) int graceMin, @Min(0) @Max(10000) int depositBps,
			@Min(0) int cancelMin, Map<String, Object> terms) {

		Rules toRules() {
			return new Rules(intervalMin, minDurationMin, maxDurationMin, noticeMin, bufferMin, holdMin, graceMin,
					depositBps, cancelMin, terms == null ? Map.of() : terms);
		}

	}

	/** @param hourlyRate centavos per hour */
	record PricingRuleRequest(@NotBlank @Size(max = 80) String name, @Min(0) @Max(1000) int priority, Integer weekday,
			LocalDate specialDate, @NotNull LocalTime starts, @NotNull LocalTime ends, @PositiveOrZero long hourlyRate,
			@NotNull LocalDate validFrom, LocalDate validTo) {

		RuleInput toInput() {
			return new RuleInput(name, priority, weekday, specialDate, starts, ends, hourlyRate, validFrom, validTo);
		}

	}

	record EndRuleRequest(@NotNull LocalDate lastDay, @Size(max = 500) String reason) {
	}

	/** @param price centavos */
	record ExtraRequest(@NotBlank @Size(max = 80) String name, @NotBlank String kind, @PositiveOrZero long price,
			@Min(1) int unitsRequired, boolean depositEligible, List<UUID> resourceIds) {

		ExtraInput toInput() {
			return new ExtraInput(name, kind, price, unitsRequired, depositEligible, resourceIds);
		}

	}

}
