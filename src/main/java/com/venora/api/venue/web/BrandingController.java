package com.venora.api.venue.web;

import java.util.UUID;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.venora.api.venue.application.BrandingService;
import com.venora.api.venue.application.BrandingService.BrandingView;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

/** The booking page's logo (every plan) and custom branding (Business plan). The owner changes them. */
@Tag(name = "Branding")
@RestController
@RequestMapping("/api/v1/businesses/{businessId}")
class BrandingController {

	private final BrandingService branding;

	BrandingController(BrandingService branding) {
		this.branding = branding;
	}

	@GetMapping("/branding")
	BrandingView get(@PathVariable UUID businessId) {
		return branding.get(businessId);
	}

	/** 409 {@code plan_feature_required} below the Business plan. Empty values clear a setting. */
	@PutMapping("/branding")
	BrandingView update(@PathVariable UUID businessId, @Valid @RequestBody BrandingRequest request) {
		return branding.update(businessId, request.brandColor(), request.welcomeText());
	}

	@PutMapping(path = "/logo", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	BrandingView uploadLogo(@PathVariable UUID businessId, @RequestPart("file") MultipartFile file) {
		return branding.uploadLogo(businessId, file);
	}

	@DeleteMapping("/logo")
	BrandingView removeLogo(@PathVariable UUID businessId) {
		return branding.removeLogo(businessId);
	}

	/** {@code brandColor}: {@code #rrggbb}, dark enough for white text (4.5:1). */
	record BrandingRequest(@Size(max = 7) String brandColor, @Size(max = 280) String welcomeText) {
	}

}
