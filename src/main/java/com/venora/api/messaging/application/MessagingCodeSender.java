package com.venora.api.messaging.application;

import java.time.Clock;
import java.time.Duration;

import org.springframework.stereotype.Component;

import com.venora.api.booking.application.ContactCodeSender;

/** Sends guest verification codes through the message channel. Codes are never stored; only their digest is. */
@Component
class MessagingCodeSender implements ContactCodeSender {

	private final MessageChannel channel;

	private final Clock clock;

	MessagingCodeSender(MessageChannel channel, Clock clock) {
		this.channel = channel;
		this.clock = clock;
	}

	@Override
	public void send(CodeMessage message) {
		long minutes = Math.max(1, Duration.between(clock.instant(), message.expiresAt()).toMinutes());
		String body = "Your " + message.businessName() + " code is " + message.code() + ". It expires in about "
				+ minutes + " minutes. If you did not ask for it, ignore this message.";
		channel.send(new MessageChannel.Outgoing("phone".equals(message.channel()) ? "sms" : "email",
				message.destination(), "Your code for " + message.businessName(), body));
	}

}
