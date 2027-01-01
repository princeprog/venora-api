package com.venora.api.shared.ratelimit;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.venora.api.shared.error.ApiException;

/** Sliding-window limit for public endpoints. In memory, because the pilot runs one instance. */
@Component
public class RateLimiter {

	private final Map<String, Deque<Instant>> hits = new ConcurrentHashMap<>();

	private final Clock clock;

	RateLimiter(Clock clock) {
		this.clock = clock;
	}

	public void check(String key, int limit, Duration window) {
		Instant now = Instant.now(clock);
		Deque<Instant> times = hits.computeIfAbsent(key, k -> new ArrayDeque<>());
		synchronized (times) {
			while (!times.isEmpty() && times.peekFirst().isBefore(now.minus(window))) {
				times.pollFirst();
			}
			if (times.size() >= limit) {
				throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "rate_limited",
						"Too many requests. Wait a few minutes and try again.");
			}
			times.addLast(now);
		}
	}

	/** Forgets all hits. Used by tests. */
	public void clear() {
		hits.clear();
	}

}
