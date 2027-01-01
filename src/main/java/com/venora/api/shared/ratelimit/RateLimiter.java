package com.venora.api.shared.ratelimit;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.venora.api.shared.error.ApiException;

/**
 * Sliding-window limit for public endpoints. In memory, because the pilot runs one instance; a second instance needs
 * a shared store. Keys whose hits have all aged out are forgotten, so a flood of new keys (one per address, say)
 * cannot grow memory without bound.
 */
@Component
public class RateLimiter {

	/** Past this many keys, a check sweeps aged-out keys first instead of waiting for the job. */
	static final int SWEEP_ABOVE = 50_000;

	private final Map<String, Window> hits = new ConcurrentHashMap<>();

	private final Clock clock;

	RateLimiter(Clock clock) {
		this.clock = clock;
	}

	public void check(String key, int limit, Duration window) {
		Instant now = Instant.now(clock);
		if (hits.size() > SWEEP_ABOVE) {
			sweep();
		}
		boolean[] refused = { false };
		// compute runs atomically per key, so a sweep never drops a hit being recorded.
		hits.compute(key, (k, found) -> {
			Window w = found == null ? new Window(window, new ArrayDeque<>()) : found;
			w.drop(now);
			if (w.times().size() >= limit) {
				refused[0] = true;
			}
			else {
				w.times().addLast(now);
			}
			return w;
		});
		if (refused[0]) {
			throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "rate_limited",
					"Too many requests. Wait a few minutes and try again.");
		}
	}

	/** Forgets keys with no hits left in their window. Runs every five minutes. */
	@Scheduled(fixedDelay = 5, timeUnit = TimeUnit.MINUTES)
	public void sweep() {
		Instant now = Instant.now(clock);
		for (String key : hits.keySet()) {
			hits.computeIfPresent(key, (k, w) -> {
				w.drop(now);
				return w.times().isEmpty() ? null : w;
			});
		}
	}

	/** How many keys are remembered. Used by tests. */
	int size() {
		return hits.size();
	}

	/** Forgets all hits. Used by tests. */
	public void clear() {
		hits.clear();
	}

	private record Window(Duration length, Deque<Instant> times) {

		void drop(Instant now) {
			Instant start = now.minus(length);
			while (!times.isEmpty() && times.peekFirst().isBefore(start)) {
				times.pollFirst();
			}
		}

	}

}
