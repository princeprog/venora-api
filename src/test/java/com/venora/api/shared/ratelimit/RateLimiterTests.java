package com.venora.api.shared.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

import com.venora.api.shared.error.ApiException;
import com.venora.api.support.MutableClock;

class RateLimiterTests {

	private final MutableClock clock = new MutableClock(Instant.parse("2027-03-01T00:00:00Z"));

	private final RateLimiter limiter = new RateLimiter(clock);

	@Test
	void refusesPastTheLimitUntilTheWindowMoves() {
		limiter.check("hold:1.2.3.4", 2, Duration.ofMinutes(10));
		limiter.check("hold:1.2.3.4", 2, Duration.ofMinutes(10));
		assertThatThrownBy(() -> limiter.check("hold:1.2.3.4", 2, Duration.ofMinutes(10)))
			.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("rate_limited"));
		limiter.check("hold:5.6.7.8", 2, Duration.ofMinutes(10));

		clock.advance(Duration.ofMinutes(11));
		limiter.check("hold:1.2.3.4", 2, Duration.ofMinutes(10));
	}

	@Test
	void forgetsKeysOnceTheirHitsAgeOut() {
		for (int i = 0; i < 1000; i++) {
			limiter.check("quote:10.0." + (i / 250) + "." + (i % 250), 5, Duration.ofMinutes(10));
		}
		limiter.check("demo:1.2.3.4", 5, Duration.ofHours(1));
		assertThat(limiter.size()).isEqualTo(1001);

		clock.advance(Duration.ofMinutes(11));
		limiter.sweep();
		// The ten-minute keys are gone; the hour-long one is still counting.
		assertThat(limiter.size()).isEqualTo(1);
	}

}
