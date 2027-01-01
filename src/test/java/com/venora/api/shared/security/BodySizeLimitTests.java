package com.venora.api.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import com.venora.api.support.IntegrationTest;

/** JSON bodies are read whole into memory, so anything over 1 MiB is refused before it is read. */
class BodySizeLimitTests extends IntegrationTest {

	@Test
	void refusesABodyOverOneMebibyte() {
		String big = "{\"name\":\"" + "x".repeat((int) BodySizeLimit.MAX_BYTES) + "\"}";
		var result = mvc.post()
			.uri("/api/v1/demo-requests")
			.contentType(MediaType.APPLICATION_JSON)
			.content(big)
			.with(csrf())
			.exchange();
		assertThat(result).hasStatus(413);
		assertThat(api.body(result).get("code").asString()).isEqualTo("payload_too_large");
	}

	@Test
	void letsAnOrdinaryBodyThrough() {
		var result = mvc.post()
			.uri("/api/v1/demo-requests")
			.contentType(MediaType.APPLICATION_JSON)
			.content("{}")
			.with(csrf())
			.exchange();
		// Reaches the controller, which checks the fields.
		assertThat(result).hasStatus(400);
	}

}
