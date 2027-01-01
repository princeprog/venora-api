package com.venora.api.customer.application;

import java.util.Locale;
import java.util.regex.Pattern;

import com.venora.api.shared.error.ApiException;

/** Normalizes guest contacts so the same person is found again. */
public final class Contacts {

	private static final Pattern EMAIL = Pattern.compile("^[^@\\s]{1,64}@[^@\\s]+\\.[^@\\s]{2,}$");

	private Contacts() {
	}

	public static String email(String value, String field) {
		if (value == null || value.isBlank()) {
			return null;
		}
		String email = value.strip().toLowerCase(Locale.ROOT);
		if (email.length() > 254 || !EMAIL.matcher(email).matches()) {
			throw ApiException.invalidField(field, "Enter a valid email address.");
		}
		return email;
	}

	/** Philippine mobile numbers become +639XXXXXXXXX; other international numbers keep their digits. */
	public static String phone(String value, String field) {
		if (value == null || value.isBlank()) {
			return null;
		}
		String digits = value.replaceAll("[\\s().-]", "");
		if (digits.matches("^09\\d{9}$")) {
			return "+63" + digits.substring(1);
		}
		if (digits.matches("^639\\d{9}$")) {
			return "+" + digits;
		}
		if (digits.matches("^\\+\\d{8,15}$")) {
			return digits;
		}
		throw ApiException.invalidField(field, "Enter a mobile number such as 0917 123 4567.");
	}

	/** Shows enough of a contact to recognize it: j***@example.com or +63917***4567. */
	public static String mask(String contact) {
		int at = contact.indexOf('@');
		if (at > 0) {
			return contact.charAt(0) + "***" + contact.substring(at);
		}
		return contact.length() <= 7 ? "***" : contact.substring(0, 6) + "***" + contact.substring(contact.length() - 4);
	}

}
