package com.venora.api.venue.web;

import java.time.Duration;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.venora.api.venue.application.PublicVenueService;
import com.venora.api.venue.application.PublicVenueService.VenuePage;
import com.venora.api.venue.application.SpaceService;
import com.venora.api.venue.application.SpaceService.ImageContent;

import io.swagger.v3.oas.annotations.tags.Tag;

/** The public booking page and space photos. */
@Tag(name = "Public venue")
@RestController
class PublicVenueController {

	private final PublicVenueService venues;

	private final SpaceService spaces;

	PublicVenueController(PublicVenueService venues, SpaceService spaces) {
		this.venues = venues;
		this.spaces = spaces;
	}

	@GetMapping("/api/v1/venues/{slug}")
	VenuePage venue(@PathVariable String slug) {
		return venues.venue(slug);
	}

	/** Public once the space and venue are published; otherwise only members of the business can see it. */
	@GetMapping("/api/v1/space-images/{imageId}")
	ResponseEntity<byte[]> image(@PathVariable UUID imageId) {
		ImageContent image = spaces.imageContent(imageId);
		CacheControl cache = image.isPublic() ? CacheControl.maxAge(Duration.ofHours(1)).cachePublic()
				: CacheControl.noStore().cachePrivate();
		return ResponseEntity.ok()
			.contentType(MediaType.parseMediaType(image.mimeType()))
			.cacheControl(cache)
			.body(image.bytes());
	}

}
