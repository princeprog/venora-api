package com.venora.api.messaging.application;

/** Where messages go. Log-only for now; an email or SMS provider can be added as another implementation. */
public interface MessageChannel {

	/** Sends one message and returns the channel's reference for it. Throws when it could not be sent. */
	String send(Outgoing message);

	/** @param channel {@code email} or {@code sms} */
	record Outgoing(String channel, String destination, String subject, String body) {
	}

}
