package com.venora.api.identity.application;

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
 * Slows down password guessing: 5 failures per account or 20 per address within 15 minutes block further tries.
 * Kept in memory because the pilot runs one instance. Keys with no recent failure are forgotten, so guesses from
 * many addresses or at many accounts cannot grow memory without bound.
 */
@Component
public class LoginThrottle {

	private static final Duration WINDOW = Duration.ofMinutes(15);

	private static final int PER_ACCOUNT = 5;

	private static final int PER_ADDRESS = 20;

	private static final int SWEEP_ABOVE = 50_000;

	private final Map<String, Deque<Instant>> failures = new ConcurrentHashMap<>();

	private final Clock clock;

	LoginThrottle(Clock clock) {
		this.clock = clock;
	}

	void check(String email, String address) {
		Instant now = Instant.now(clock);
		if (count("e:" + email.toLowerCase(), now) >= PER_ACCOUNT || count("a:" + address, now) >= PER_ADDRESS) {
			throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "too_many_attempts",
					"Too many failed sign-in attempts. Wait 15 minutes and try again.");
		}
	}

	void recordFailure(String email, String address) {
		Instant now = Instant.now(clock);
		if (failures.size() > SWEEP_ABOVE) {
			sweep();
		}
		add("e:" + email.toLowerCase(), now);
		add("a:" + address, now);
	}

	void recordSuccess(String email) {
		failures.remove("e:" + email.toLowerCase());
	}

	/** Forgets keys with no failure in the last 15 minutes. Runs every five minutes. */
	@Scheduled(fixedDelay = 5, timeUnit = TimeUnit.MINUTES)
	public void sweep() {
		Instant now = Instant.now(clock);
		for (String key : failures.keySet()) {
			failures.computeIfPresent(key, (k, times) -> {
				drop(times, now);
				return times.isEmpty() ? null : times;
			});
		}
	}

	/** Forgets all failures. Used by tests. */
	public void clear() {
		failures.clear();
	}

	private int count(String key, Instant now) {
		int[] size = { 0 };
		failures.computeIfPresent(key, (k, times) -> {
			drop(times, now);
			size[0] = times.size();
			return times;
		});
		return size[0];
	}

	private void add(String key, Instant now) {
		// compute runs atomically per key, so a sweep never drops a failure being recorded.
		failures.compute(key, (k, times) -> {
			Deque<Instant> list = times == null ? new ArrayDeque<>() : times;
			list.addLast(now);
			return list;
		});
	}

	private static void drop(Deque<Instant> times, Instant now) {
		while (!times.isEmpty() && times.peekFirst().isBefore(now.minus(WINDOW))) {
			times.pollFirst();
		}
	}

}
