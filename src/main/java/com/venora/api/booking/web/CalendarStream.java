package com.venora.api.booking.web;

import java.io.IOException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.venora.api.platform.application.OutboxHandler;

/**
 * Pushes calendar changes to staff screens with Server-Sent Events. Each event carries only ids, state and
 * reference; the screen refetches what it shows, and refetches everything after a reconnect.
 */
@Component
class CalendarStream implements OutboxHandler {

	private static final Logger log = LoggerFactory.getLogger(CalendarStream.class);

	static final Duration TIMEOUT = Duration.ofMinutes(30);

	private static final Set<String> PREFIXES = Set.of("booking.", "payment.", "block.", "review.", "refund.",
			"waitlist.");

	private final Map<UUID, Set<Subscriber>> subscribers = new ConcurrentHashMap<>();

	SseEmitter subscribe(UUID businessId, UUID branchId) {
		SseEmitter emitter = new SseEmitter(TIMEOUT.toMillis());
		Subscriber subscriber = new Subscriber(branchId, emitter);
		Set<Subscriber> set = subscribers.computeIfAbsent(businessId, id -> ConcurrentHashMap.newKeySet());
		set.add(subscriber);
		Runnable remove = () -> set.remove(subscriber);
		emitter.onCompletion(remove);
		emitter.onTimeout(() -> {
			remove.run();
			emitter.complete();
		});
		emitter.onError(error -> remove.run());
		send(set, subscriber, SseEmitter.event().name("ready").data(Map.of("branchId", branchId.toString())));
		return emitter;
	}

	@Override
	public boolean handles(String topic) {
		return PREFIXES.stream().anyMatch(topic::startsWith);
	}

	@Override
	public void handle(Message message) {
		Set<Subscriber> set = subscribers.get(message.businessId());
		Object branch = message.payload().get("branchId");
		if (set == null || set.isEmpty() || branch == null) {
			return;
		}
		Map<String, Object> data = new LinkedHashMap<>();
		data.put("topic", message.topic());
		data.put("eventId", message.id().toString());
		for (String key : new String[] { "reservationId", "blockId", "entryId", "reference", "state", "spaceId" }) {
			Object value = message.payload().get(key);
			if (value != null) {
				data.put(key, value);
			}
		}
		for (Subscriber s : set) {
			if (s.branchId().toString().equals(branch.toString())) {
				send(set, s, SseEmitter.event().id(message.id().toString()).name("calendar").data(data));
			}
		}
	}

	/** Keeps proxies from closing idle connections. */
	@Scheduled(fixedDelayString = "PT25S", initialDelayString = "PT25S")
	void heartbeat() {
		subscribers.values().forEach(set -> set.forEach(s -> send(set, s, SseEmitter.event().comment("ping"))));
	}

	int count(UUID businessId) {
		Set<Subscriber> set = subscribers.get(businessId);
		return set == null ? 0 : set.size();
	}

	private static void send(Set<Subscriber> set, Subscriber s, SseEmitter.SseEventBuilder event) {
		try {
			s.emitter().send(event);
		}
		catch (IOException | IllegalStateException ex) {
			log.debug("Calendar stream closed: {}", ex.getMessage());
			set.remove(s);
		}
	}

	private record Subscriber(UUID branchId, SseEmitter emitter) {
	}

}
