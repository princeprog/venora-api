package com.venora.api.identity.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.identity.domain.SessionRepository;

/** Removes sessions that expired more than 30 days ago. */
@Component
class SessionCleanup {

	private final SessionRepository sessions;

	private final Clock clock;

	SessionCleanup(SessionRepository sessions, Clock clock) {
		this.sessions = sessions;
		this.clock = clock;
	}

	@Scheduled(cron = "0 17 3 * * *")
	@Transactional
	public void run() {
		sessions.deleteExpiredBefore(Instant.now(clock).minus(Duration.ofDays(30)));
	}

}
