package com.venora.api.booking.application;

import java.security.SecureRandom;

import org.springframework.stereotype.Component;

import com.venora.api.booking.domain.ReservationRepository;

/** Booking references guests can read out: VN- and six characters without look-alikes (0/O, 1/I/L). */
@Component
class References {

	private static final char[] ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ".toCharArray();

	private static final SecureRandom RANDOM = new SecureRandom();

	private final ReservationRepository reservations;

	References(ReservationRepository reservations) {
		this.reservations = reservations;
	}

	String next() {
		while (true) {
			StringBuilder ref = new StringBuilder("VN-");
			for (int i = 0; i < 6; i++) {
				ref.append(ALPHABET[RANDOM.nextInt(ALPHABET.length)]);
			}
			if (!reservations.existsByReference(ref.toString())) {
				return ref.toString();
			}
		}
	}

}
