package com.venora.api.access.application;

import java.time.Instant;
import java.util.UUID;

/** Events the access module publishes. Listeners run in the same transaction. */
public final class AccessEvents {

	private AccessEvents() {
	}

	/** An owner invitation was approved: {@code purpose} is first_owner or ownership_transfer. */
	public record OwnerApproved(UUID businessId, UUID userId, UUID memberId, String purpose, Instant at) {
	}

	public record MemberJoined(UUID businessId, UUID userId, UUID memberId, String roleKind, Instant at) {
	}

}
