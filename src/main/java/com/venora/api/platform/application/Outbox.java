package com.venora.api.platform.application;

import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.json.JsonMapper;

/** Records an event in the same transaction as the change it announces. {@link OutboxDispatcher} delivers it. */
@Service
public class Outbox {

	private final JdbcClient jdbc;

	private final JsonMapper json;

	Outbox(JdbcClient jdbc, JsonMapper json) {
		this.jdbc = jdbc;
		this.json = json;
	}

	/** The event's payload, for handlers that deliver later (messages render from it at send time). */
	@Transactional(readOnly = true)
	public java.util.Optional<Map<String, Object>> payload(UUID eventId) {
		return jdbc.sql("select payload::text from platform.outbox_events where id = :id")
			.param("id", eventId)
			.query(String.class)
			.optional()
			.map(text -> json.readValue(text, new tools.jackson.core.type.TypeReference<Map<String, Object>>() {
			}));
	}

	/** Removes a secret (such as a guest's private link) from a delivered event's payload. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void scrub(UUID eventId, String key) {
		jdbc.sql("update platform.outbox_events set payload = payload - :key, updated_at = now() where id = :id")
			.param("key", key)
			.param("id", eventId)
			.update();
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public UUID add(UUID businessId, String topic, Map<String, Object> payload) {
		return jdbc.sql("""
				insert into platform.outbox_events (business_id, topic, payload)
				values (:business, :topic, cast(:payload as jsonb)) returning id
				""")
			.param("business", businessId)
			.param("topic", topic)
			.param("payload", json.writeValueAsString(payload))
			.query(UUID.class)
			.single();
	}

}
