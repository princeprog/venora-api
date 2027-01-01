package com.venora.api.support;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

/** A clock tests can set and move forward. */
public class MutableClock extends Clock {

	public static final ZoneId MANILA = ZoneId.of("Asia/Manila");

	private volatile Instant now;

	public MutableClock(Instant start) {
		this.now = start;
	}

	public void set(Instant instant) {
		this.now = instant;
	}

	/** Sets the clock to a Manila wall-clock time, for example {@code "2027-03-05T16:00"}. */
	public void setManila(String localDateTime) {
		this.now = LocalDateTime.parse(localDateTime).atZone(MANILA).toInstant();
	}

	public void advance(Duration duration) {
		this.now = now.plus(duration);
	}

	@Override
	public ZoneId getZone() {
		return ZoneOffset.UTC;
	}

	@Override
	public Clock withZone(ZoneId zone) {
		return Clock.fixed(now, zone);
	}

	@Override
	public Instant instant() {
		return now;
	}

}
