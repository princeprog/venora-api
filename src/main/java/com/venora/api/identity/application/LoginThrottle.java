package com.venora.api.identity.application;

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

/**
 * Slows down password guessing: 5 failures per account or 20 per address within 15 minutes block further tries.
 * Kept in memory because the pilot runs one instance.
 */
@Component
public class LoginThrottle {

	private static final Duration WINDOW = Duration.ofMinutes(15);

	private static final int PER_ACCOUNT = 5;

	private static final int PER_ADDRESS = 20;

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
		add("e:" + email.toLowerCase(), now);
		add("a:" + address, now);
	}

	void recordSuccess(String email) {
		failures.remove("e:" + email.toLowerCase());
	}

	/** Forgets all failures. Used by tests. */
	public void clear() {
		failures.clear();
	}

	private int count(String key, Instant now) {
		Deque<Instant> times = failures.get(key);
		if (times == null) {
			return 0;
		}
		synchronized (times) {
			while (!times.isEmpty() && times.peekFirst().isBefore(now.minus(WINDOW))) {
				times.pollFirst();
			}
			return times.size();
		}
	}

	private void add(String key, Instant now) {
		Deque<Instant> times = failures.computeIfAbsent(key, k -> new ArrayDeque<>());
		synchronized (times) {
			times.addLast(now);
		}
	}

}
