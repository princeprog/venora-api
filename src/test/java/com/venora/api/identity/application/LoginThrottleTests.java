package com.venora.api.identity.application;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

import com.venora.api.support.MutableClock;

class LoginThrottleTests {

	private final MutableClock clock = new MutableClock(Instant.parse("2027-03-01T00:00:00Z"));

	private final LoginThrottle throttle = new LoginThrottle(clock);

	@Test
	void blocksAnAccountAfterFiveFailuresForFifteenMinutes() {
		for (int i = 0; i < 5; i++) {
			throttle.recordFailure("Ana@Example.com", "10.0.0." + i);
		}
		assertThatThrownBy(() -> throttle.check("ana@example.com", "10.0.0.9")).hasMessageContaining("15 minutes");

		clock.advance(Duration.ofMinutes(16));
		throttle.sweep();
		assertThatCode(() -> throttle.check("ana@example.com", "10.0.0.9")).doesNotThrowAnyException();
	}

	@Test
	void blocksAnAddressAfterTwentyFailuresAcrossAccounts() {
		for (int i = 0; i < 20; i++) {
			throttle.recordFailure("guess" + i + "@example.com", "10.0.0.1");
		}
		assertThatThrownBy(() -> throttle.check("someone@example.com", "10.0.0.1")).hasMessageContaining("15 minutes");
		assertThatCode(() -> throttle.check("someone@example.com", "10.0.0.2")).doesNotThrowAnyException();
	}

}
