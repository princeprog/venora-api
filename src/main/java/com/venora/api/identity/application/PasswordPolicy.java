package com.venora.api.identity.application;

import java.nio.charset.StandardCharsets;

import com.venora.api.shared.error.ApiException;

/** 10 to 72 bytes: bcrypt ignores anything past 72 bytes, so longer passwords are refused rather than cut. */
final class PasswordPolicy {

	static final int MIN_LENGTH = 10;

	static final int MAX_BYTES = 72;

	private PasswordPolicy() {
	}

	static void check(String field, String password, String email) {
		if (password == null || password.length() < MIN_LENGTH) {
			throw ApiException.invalidField(field, "Use at least " + MIN_LENGTH + " characters.");
		}
		if (password.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
			throw ApiException.invalidField(field, "Use at most " + MAX_BYTES + " characters.");
		}
		if (password.isBlank() || (email != null && password.equalsIgnoreCase(email.strip()))) {
			throw ApiException.invalidField(field, "Choose a password that is not your email address.");
		}
	}

}
