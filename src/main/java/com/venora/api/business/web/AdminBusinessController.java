package com.venora.api.business.web;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.venora.api.business.application.BusinessService;
import com.venora.api.business.application.BusinessService.BusinessView;
import com.venora.api.business.application.BusinessService.CreateBusiness;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Tag(name = "Admin: businesses")
@RestController
@RequestMapping("/api/v1/admin/businesses")
class AdminBusinessController {

	private final BusinessService businesses;

	AdminBusinessController(BusinessService businesses) {
		this.businesses = businesses;
	}

	/** Creates a pending business with its plan and owner contact. Invite the owner next. */
	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	BusinessView create(@Valid @RequestBody CreateRequest request) {
		return businesses.create(new CreateBusiness(request.name(), request.slug(), request.type(), request.ownerName(),
				request.ownerEmail(), request.planCode(), request.demoRequestId()));
	}

	@GetMapping
	List<BusinessView> search(@RequestParam(required = false) String query) {
		return businesses.search(query);
	}

	@GetMapping("/{businessId}")
	BusinessView get(@PathVariable UUID businessId) {
		return businesses.get(businessId);
	}

	record CreateRequest(@NotBlank @Size(max = 120) String name, @NotBlank @Size(max = 60) String slug,
			@NotBlank @Size(max = 60) String type, @NotBlank @Size(max = 120) String ownerName,
			@NotBlank @Email @Size(max = 254) String ownerEmail, @NotBlank String planCode, UUID demoRequestId) {
	}

}
