package com.venora.api.platform.application;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.security.Tokens;

import tools.jackson.databind.json.JsonMapper;

/**
 * Makes an operation idempotent by a client-chosen key. The key row is inserted in the caller's transaction, so a
 * failed attempt leaves nothing behind and a concurrent duplicate waits for the first to finish, then gets its
 * result. The same key with a different body is rejected.
 */
@Service
public class RequestKeys {

	public static final String HEADER = "Idempotency-Key";

	private static final Duration KEEP = Duration.ofHours(24);

	private final JdbcClient jdbc;

	private final JsonMapper json;

	private final Clock clock;

	RequestKeys(JdbcClient jdbc, JsonMapper json, Clock clock) {
		this.jdbc = jdbc;
		this.json = json;
		this.clock = clock;
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public <T> T once(Key key, Object input, Class<T> type, Supplier<T> action) {
		if (key.key() == null || key.key().length() < 8 || key.key().length() > 200) {
			throw ApiException.badRequest("request_key_required",
					"Send an Idempotency-Key header of 8 to 200 characters with this request.");
		}
		String hash = Tokens.digest(json.writeValueAsString(input));
		Optional<UUID> inserted = jdbc.sql("""
				insert into platform.request_keys (business_id, actor_id, scope, operation, key, input_hash, expires_at)
				values (:business, :actor, :scope, :operation, :key, :hash, :expires)
				on conflict (scope, operation, key) do nothing
				returning id
				""")
			.param("business", key.businessId())
			.param("actor", key.actorId())
			.param("scope", key.scope())
			.param("operation", key.operation())
			.param("key", key.key())
			.param("hash", hash)
			.param("expires", java.sql.Timestamp.from(clock.instant().plus(KEEP)))
			.query(UUID.class)
			.optional();
		if (inserted.isEmpty()) {
			Saved saved = jdbc.sql("""
					select input_hash, result::text from platform.request_keys
					where scope = :scope and operation = :operation and key = :key
					""")
				.param("scope", key.scope())
				.param("operation", key.operation())
				.param("key", key.key())
				.query((rs, n) -> new Saved(rs.getString(1), rs.getString(2)))
				.single();
			if (!saved.hash().equals(hash)) {
				throw ApiException.unprocessable("request_key_reused",
						"This request key was already used for a different request.");
			}
			if (saved.result() == null) {
				throw new ApiException(HttpStatus.CONFLICT, "request_in_progress",
						"The same request is still being processed. Try again shortly.");
			}
			return json.readValue(saved.result(), type);
		}
		T result = action.get();
		jdbc.sql("update platform.request_keys set result = cast(:result as jsonb), status_code = 201, updated_at = now() where id = :id")
			.param("result", json.writeValueAsString(result))
			.param("id", inserted.get())
			.update();
		return result;
	}

	/** Old keys are operational data, not history, so they are removed after a day. */
	@Scheduled(cron = "0 41 * * * *")
	@Transactional
	public int removeExpired() {
		return jdbc.sql("delete from platform.request_keys where expires_at < :now")
			.param("now", java.sql.Timestamp.from(clock.instant()))
			.update();
	}

	public record Key(UUID businessId, UUID actorId, String scope, String operation, String key) {
	}

	private record Saved(String hash, String result) {
	}

}
