package com.venora.api.platform.application;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Receives outbox events after the change committed. Runs in its own transaction and may see the same event again
 * after a failure, so handlers must be idempotent by {@link Message#id()}.
 */
public interface OutboxHandler {

	boolean handles(String topic);

	void handle(Message message);

	record Message(UUID id, UUID businessId, String topic, Map<String, Object> payload, Instant createdAt) {
	}

}
