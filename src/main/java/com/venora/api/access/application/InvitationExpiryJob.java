package com.venora.api.access.application;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Expires unclaimed links after 24 hours. Links are also expired lazily when opened. */
@Component
class InvitationExpiryJob {

	private final InvitationService invitations;

	InvitationExpiryJob(InvitationService invitations) {
		this.invitations = invitations;
	}

	@Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT1M")
	void run() {
		invitations.expireDueLinks();
	}

}
