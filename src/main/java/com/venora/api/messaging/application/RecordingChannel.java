package com.venora.api.messaging.application;

import java.time.Clock;
import java.time.Instant;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedDeque;

import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Browser tests only ({@code e2e} profile): logs each message like {@link LogChannel} and keeps the latest ones in
 * memory, so a test can read the code a guest would receive. Never active with real data.
 */
@Component
@Primary
@Profile("e2e")
public class RecordingChannel implements MessageChannel {

	private static final int KEEP = 500;

	private final LogChannel log;

	private final Clock clock;

	private final Deque<Recorded> recent = new ConcurrentLinkedDeque<>();

	RecordingChannel(LogChannel log, Clock clock) {
		this.log = log;
		this.clock = clock;
	}

	@Override
	public String send(Outgoing message) {
		String reference = log.send(message);
		recent.addFirst(new Recorded(message.channel(), message.destination(), message.subject(), message.body(),
				clock.instant()));
		while (recent.size() > KEEP) {
			recent.pollLast();
		}
		return reference;
	}

	/** Messages sent to this address or number, newest first. */
	public List<Recorded> sentTo(String destination) {
		String wanted = destination.trim().toLowerCase(Locale.ROOT);
		return recent.stream().filter(m -> m.destination().trim().toLowerCase(Locale.ROOT).equals(wanted)).toList();
	}

	public record Recorded(String channel, String destination, String subject, String body, Instant sentAt) {
	}

}
