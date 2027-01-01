package com.venora.api.messaging.application;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.venora.api.customer.application.Contacts;

/**
 * Writes messages to the API log instead of sending them. The destination is masked; the body is kept so a pilot
 * venue can read codes and links while no email or SMS provider is connected.
 */
@Component
@ConditionalOnProperty(name = "venora.messages.channel", havingValue = "log", matchIfMissing = true)
class LogChannel implements MessageChannel {

	private static final Logger log = LoggerFactory.getLogger("venora.messages");

	@Override
	public String send(Outgoing message) {
		String ref = "log-" + UUID.randomUUID();
		log.info("Message {} by {} to {}: {}\n{}", ref, message.channel(), Contacts.mask(message.destination()),
				message.subject(), message.body());
		return ref;
	}

}
