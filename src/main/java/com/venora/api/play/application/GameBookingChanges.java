package com.venora.api.play.application;

import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.venora.api.platform.application.OutboxHandler;

/**
 * Keeps games in step with the venue's bookings. A moved booking pauses its game until the organizer confirms the
 * new time; a canceled or expired one cancels the game. Runs inside the outbox dispatcher's transaction, so it only
 * reads and writes and never throws on purpose.
 */
@Component
class GameBookingChanges implements OutboxHandler {

	private static final Set<String> TOPICS = Set.of("booking.moved", "booking.canceled", "booking.expired");

	private final GameService games;

	GameBookingChanges(GameService games) {
		this.games = games;
	}

	@Override
	public boolean handles(String topic) {
		return TOPICS.contains(topic);
	}

	@Override
	public void handle(Message message) {
		Object id = message.payload().get("reservationId");
		if (id == null) {
			return;
		}
		UUID reservationId = UUID.fromString(id.toString());
		switch (message.topic()) {
			case "booking.moved" -> games.bookingMoved(reservationId);
			case "booking.canceled" -> games.bookingGone(reservationId, "The venue booking was canceled.");
			default -> games.bookingGone(reservationId, "The venue booking expired before it was confirmed.");
		}
	}

}
