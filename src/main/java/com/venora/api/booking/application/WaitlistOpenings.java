package com.venora.api.booking.application;

import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.venora.api.platform.application.OutboxHandler;

/**
 * When a booking is canceled, expires or moves, or a closure ends, the branch's waiting list is checked at once.
 * The outbox delivers this after the change committed, so the freed allocations are visible.
 */
@Component
class WaitlistOpenings implements OutboxHandler {

	private static final Set<String> TOPICS = Set.of("booking.canceled", "booking.expired", "booking.moved",
			"block.canceled");

	private final WaitlistService waitlist;

	WaitlistOpenings(WaitlistService waitlist) {
		this.waitlist = waitlist;
	}

	@Override
	public boolean handles(String topic) {
		return TOPICS.contains(topic);
	}

	@Override
	public void handle(Message message) {
		Object branch = message.payload().get("branchId");
		if (branch != null) {
			waitlist.offerOpenings(UUID.fromString(branch.toString()));
		}
	}

}
