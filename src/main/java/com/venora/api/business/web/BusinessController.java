package com.venora.api.business.web;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.venora.api.business.application.BranchService;
import com.venora.api.business.application.BranchService.BranchInput;
import com.venora.api.business.application.BranchService.BranchView;
import com.venora.api.business.application.BusinessService;
import com.venora.api.business.application.BusinessService.BusinessView;
import com.venora.api.business.application.BusinessService.UpdateProfile;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Tag(name = "Business")
@RestController
@RequestMapping("/api/v1/businesses/{businessId}")
class BusinessController {

	private final BusinessService businesses;

	private final BranchService branches;

	BusinessController(BusinessService businesses, BranchService branches) {
		this.businesses = businesses;
		this.branches = branches;
	}

	@GetMapping
	BusinessView get(@PathVariable UUID businessId) {
		return businesses.getForMember(businessId);
	}

	@PatchMapping
	BusinessView updateProfile(@PathVariable UUID businessId, @Valid @RequestBody ProfileRequest request) {
		return businesses.updateProfile(businessId, new UpdateProfile(request.name(), request.type(), request.contact(),
				request.paymentInstructions(), request.logoUrl()));
	}

	@GetMapping("/branches")
	List<BranchView> branches(@PathVariable UUID businessId) {
		return branches.list(businessId);
	}

	@PostMapping("/branches")
	@ResponseStatus(HttpStatus.CREATED)
	BranchView createBranch(@PathVariable UUID businessId, @Valid @RequestBody BranchRequest request) {
		return branches.create(businessId, request.toInput());
	}

	@PutMapping("/branches/{branchId}")
	BranchView updateBranch(@PathVariable UUID businessId, @PathVariable UUID branchId,
			@Valid @RequestBody BranchRequest request) {
		return branches.update(businessId, branchId, request.toInput());
	}

	@PostMapping("/branches/{branchId}/status")
	BranchView setBranchActive(@PathVariable UUID businessId, @PathVariable UUID branchId,
			@Valid @RequestBody StatusRequest request) {
		return branches.setActive(businessId, branchId, request.active(), request.reason());
	}

	record ProfileRequest(@NotBlank @Size(max = 120) String name, @NotBlank @Size(max = 60) String type,
			Map<String, Object> contact, Map<String, Object> paymentInstructions, @Size(max = 500) String logoUrl) {
	}

	record BranchRequest(@NotBlank @Size(max = 120) String name, @NotBlank @Size(max = 300) String address,
			@NotBlank String timeZone, @Size(max = 40) String phone) {

		BranchInput toInput() {
			return new BranchInput(name, address, timeZone, phone);
		}

	}

	record StatusRequest(@NotNull Boolean active, @Size(max = 500) String reason) {
	}

}
