package com.venora.api.support;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Primary;

import com.venora.api.booking.application.ContactCodeSender;

/** Keeps the last code sent to each destination so tests can type it in, like a guest reading their phone. */
@TestComponent
@Primary
public class RecordingCodeSender implements ContactCodeSender {

	private final Map<String, String> codes = new ConcurrentHashMap<>();

	@Override
	public void send(CodeMessage message) {
		codes.put(message.destination(), message.code());
	}

	public String lastCode(String destination) {
		String code = codes.get(destination);
		if (code == null) {
			throw new AssertionError("No code was sent to " + destination);
		}
		return code;
	}

	public boolean sentTo(String destination) {
		return codes.containsKey(destination);
	}

	public void clear() {
		codes.clear();
	}

}
