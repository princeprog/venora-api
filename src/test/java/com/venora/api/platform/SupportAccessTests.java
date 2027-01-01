package com.venora.api.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.venora.api.support.IntegrationTest;

/** The platform team has no automatic right to a venue's records. */
class SupportAccessTests extends IntegrationTest {

	@Test
	void theAdminNeedsAnOpenCaseToReadABusiness() {
		var venue = fixtures.venue("banilad");

		assertThat(api.get("/api/v1/businesses/" + venue.id() + "/branches", venue.admin().session())).hasStatus(403);

		var opened = api.post("/api/v1/admin/businesses/" + venue.id() + "/support-cases",
				Map.of("purpose", "Owner reports a missing booking", "contact", "Owner by phone", "hours", 2),
				venue.admin().session());
		assertThat(opened).hasStatus(201);
		assertThat(api.get("/api/v1/businesses/" + venue.id() + "/branches", venue.admin().session())).hasStatusOk();

		clock.advance(Duration.ofHours(3));
		var admin = fixtures.signIn("admin@venora.test");
		assertThat(api.get("/api/v1/businesses/" + venue.id() + "/branches", admin.session())).hasStatus(403);
	}

	@Test
	void supportAccessIsReadOnly() {
		var venue = fixtures.venue("banilad");
		api.post("/api/v1/admin/businesses/" + venue.id() + "/support-cases",
				Map.of("purpose", "Check setup", "contact", "Owner", "hours", 2), venue.admin().session());

		var result = api.post("/api/v1/businesses/" + venue.id() + "/branches",
				Map.of("name", "Sneaky", "address", "Cebu", "timeZone", "Asia/Manila"), venue.admin().session());

		assertThat(result).hasStatus(403);
	}

}
