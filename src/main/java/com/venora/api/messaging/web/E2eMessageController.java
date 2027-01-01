package com.venora.api.messaging.web;

import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.venora.api.messaging.application.RecordingChannel;
import com.venora.api.messaging.application.RecordingChannel.Recorded;

/**
 * Browser tests only ({@code e2e} profile): the platform admin reads messages Venora "sent", such as a guest's
 * verification code, because messages are log-only for now. Under {@code /admin}, so it needs a platform admin.
 */
@RestController
@Profile("e2e")
class E2eMessageController {

	private final RecordingChannel channel;

	E2eMessageController(RecordingChannel channel) {
		this.channel = channel;
	}

	@GetMapping("/api/v1/admin/e2e/messages")
	List<Recorded> messages(@RequestParam String to) {
		return channel.sentTo(to);
	}

}
