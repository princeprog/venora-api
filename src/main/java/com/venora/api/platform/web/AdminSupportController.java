package com.venora.api.platform.web;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.venora.api.platform.application.SupportAccess;
import com.venora.api.platform.application.SupportAccess.SupportCaseView;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Tag(name = "Admin: support")
@RestController
class AdminSupportController {

	private final SupportAccess support;

	AdminSupportController(SupportAccess support) {
		this.support = support;
	}

	/** Records why the platform team needs to see this business, and for how long. */
	@PostMapping("/api/v1/admin/businesses/{businessId}/support-cases")
	@ResponseStatus(HttpStatus.CREATED)
	SupportCaseView open(@PathVariable UUID businessId, @Valid @RequestBody OpenRequest request) {
		return support.open(businessId, request.purpose(), request.contact(), request.hours());
	}

	@PostMapping("/api/v1/admin/support-cases/{caseId}/close")
	SupportCaseView close(@PathVariable UUID caseId, @Valid @RequestBody CloseRequest request) {
		return support.close(caseId, request.outcome());
	}

	@GetMapping("/api/v1/admin/support-cases")
	List<SupportCaseView> list(@RequestParam(required = false) UUID businessId) {
		return support.list(businessId);
	}

	record OpenRequest(@NotBlank @Size(max = 500) String purpose, @NotBlank @Size(max = 200) String contact,
			@Min(1) @Max(72) int hours) {
	}

	record CloseRequest(@NotBlank @Size(max = 1000) String outcome) {
	}

}
