package com.venora.api.messaging.application;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;

import org.springframework.stereotype.Component;

import com.venora.api.booking.application.ContactCodeSender;
import com.venora.api.config.VenoraProperties;

/** Sends guest verification codes through the message channel. Codes are never stored; only their digest is. */
@Component
class MessagingCodeSender implements ContactCodeSender {

	private final MessageChannel channel;

	private final Clock clock;

	private final String webHost;

	MessagingCodeSender(MessageChannel channel, Clock clock, VenoraProperties properties) {
		this.channel = channel;
		this.clock = clock;
		this.webHost = URI.create(properties.web().baseUrl()).getHost();
	}

	@Override
	public void send(CodeMessage message) {
		long minutes = Math.max(1, Duration.between(clock.instant(), message.expiresAt()).toMinutes());
		String body = "Your " + message.businessName() + " code is " + message.code() + ". It expires in about "
				+ minutes + " minutes. If you did not ask for it, ignore this message.";
		boolean sms = "phone".equals(message.channel());
		if (sms && webHost != null) {
			// Origin-bound last line: phones offer the code only on Venora's own site (WebOTP and one-time-code
			// autofill), which also guards against a look-alike site asking for it.
			body += "\n\n@" + webHost + " #" + message.code();
		}
		channel.send(new MessageChannel.Outgoing(sms ? "sms" : "email", message.destination(),
				"Your code for " + message.businessName(), body));
	}

}
