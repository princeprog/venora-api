package com.venora.api.booking.application;

import java.util.Locale;

import com.venora.api.booking.domain.Reservation;
import com.venora.api.shared.error.ApiException;

/**
 * The QR code on a guest's booking page holds {@code VENORA:<reference>}. It carries no secret: scanning only finds
 * the booking, and checking in still needs a signed-in member with {@code bookings.manage} at its branch.
 */
final class CheckInCodes {

	static final String PREFIX = "VENORA:";

	private CheckInCodes() {
	}

	/** The code for bookings the guest can check in with (confirmed or already checked in), otherwise null. */
	static String of(Reservation r) {
		return r.getState() == Reservation.State.CONFIRMED || r.getState() == Reservation.State.CHECKED_IN
				? PREFIX + r.getReference() : null;
	}

	/** The reference in a scanned code; a typed reference without the prefix works too. */
	static String reference(String code) {
		String text = code == null ? "" : code.strip().toUpperCase(Locale.ROOT);
		if (text.startsWith(PREFIX)) {
			text = text.substring(PREFIX.length()).strip();
		}
		if (text.isEmpty() || text.length() > 20) {
			throw ApiException.invalidField("code", "Scan the QR code on the guest's booking page.");
		}
		return text;
	}

}
