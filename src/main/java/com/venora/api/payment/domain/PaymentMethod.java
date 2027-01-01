package com.venora.api.payment.domain;

import jakarta.persistence.EnumeratedValue;

/** How a guest paid the venue. Every method is verified by staff; there is no payment provider. */
public enum PaymentMethod {

	CASH, GCASH, MAYA, BANK_TRANSFER;

	@EnumeratedValue
	private final String value = name().toLowerCase();

	public String value() {
		return value;
	}

	public static PaymentMethod of(String text) {
		for (PaymentMethod m : values()) {
			if (m.value.equals(text)) {
				return m;
			}
		}
		return null;
	}

}
