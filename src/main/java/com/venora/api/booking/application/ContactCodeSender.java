package com.venora.api.booking.application;

import java.time.Instant;

/** Delivers a one-time code to a guest. Swappable: log only for now, email or SMS later. */
public interface ContactCodeSender {

	void send(CodeMessage message);

	record CodeMessage(String businessName, String channel, String destination, String code, Instant expiresAt) {
	}

}
