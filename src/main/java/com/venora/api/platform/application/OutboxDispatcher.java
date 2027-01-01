package com.venora.api.platform.application;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.venora.api.platform.application.OutboxHandler.Message;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Delivers pending outbox events to their handlers, one event per transaction. Rows are claimed with
 * {@code FOR UPDATE SKIP LOCKED}, failures retry with backoff, and an event is marked failed after 8 attempts.
 */
@Component
public class OutboxDispatcher {

	private static final Logger log = LoggerFactory.getLogger(OutboxDispatcher.class);

	private static final int MAX_ATTEMPTS = 8;

	private final JdbcClient jdbc;

	private final JsonMapper json;

	private final List<OutboxHandler> handlers;

	private final TransactionTemplate tx;

	private final Clock clock;

	OutboxDispatcher(JdbcClient jdbc, JsonMapper json, List<OutboxHandler> handlers, PlatformTransactionManager tm,
			Clock clock) {
		this.jdbc = jdbc;
		this.json = json;
		this.handlers = handlers;
		this.tx = new TransactionTemplate(tm);
		this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.clock = clock;
	}

	@Scheduled(fixedDelayString = "PT2S", initialDelayString = "PT10S")
	public void run() {
		dispatchPending();
	}

	/** Delivers what is due now and returns how many events were delivered. */
	public int dispatchPending() {
		List<UUID> due = jdbc.sql("""
				select id from platform.outbox_events
				where state = 'pending' and (retry_at is null or retry_at <= :now)
				order by created_at limit 100
				""").param("now", java.sql.Timestamp.from(clock.instant())).query(UUID.class).list();
		int delivered = 0;
		for (UUID id : due) {
			try {
				if (Boolean.TRUE.equals(tx.execute(status -> deliver(id)))) {
					delivered++;
				}
			}
			catch (RuntimeException ex) {
				log.warn("Outbox event {} failed: {}", id, ex.getMessage());
				tx.executeWithoutResult(status -> recordFailure(id, ex));
			}
		}
		return delivered;
	}

	private boolean deliver(UUID id) {
		Optional<Message> claimed = jdbc.sql("""
				select id, business_id, topic, payload::text, created_at from platform.outbox_events
				where id = :id and state = 'pending' for update skip locked
				""").param("id", id).query((rs, n) -> new Message(rs.getObject(1, UUID.class),
						rs.getObject(2, UUID.class), rs.getString(3), parse(rs.getString(4)),
						rs.getTimestamp(5).toInstant())).optional();
		if (claimed.isEmpty()) {
			return false;
		}
		Message message = claimed.get();
		for (OutboxHandler handler : handlers) {
			if (handler.handles(message.topic())) {
				handler.handle(message);
			}
		}
		jdbc.sql("update platform.outbox_events set state = 'published', published_at = :now, attempts = attempts + 1, updated_at = now() where id = :id")
			.param("now", java.sql.Timestamp.from(clock.instant()))
			.param("id", id)
			.update();
		return true;
	}

	private void recordFailure(UUID id, RuntimeException ex) {
		Integer attempts = jdbc.sql("select attempts from platform.outbox_events where id = :id for update")
			.param("id", id)
			.query(Integer.class)
			.single() + 1;
		String state = attempts >= MAX_ATTEMPTS ? "failed" : "pending";
		Duration backoff = Duration.ofSeconds(Math.min(3600, (long) Math.pow(2, attempts) * 5));
		jdbc.sql("""
				update platform.outbox_events set attempts = :attempts, state = :state, retry_at = :retry,
				last_error = :error, updated_at = now() where id = :id
				""")
			.param("attempts", attempts)
			.param("state", state)
			.param("retry", java.sql.Timestamp.from(clock.instant().plus(backoff)))
			.param("error", String.valueOf(ex.getMessage()))
			.param("id", id)
			.update();
	}

	private Map<String, Object> parse(String payload) {
		return json.readValue(payload, new TypeReference<Map<String, Object>>() {
		});
	}

}
