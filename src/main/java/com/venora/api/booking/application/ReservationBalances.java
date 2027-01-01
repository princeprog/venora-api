package com.venora.api.booking.application;

import java.util.UUID;

/**
 * Verified money on a booking, provided by the payment module. Only verified funds count; uploaded proofs add zero.
 */
public interface ReservationBalances {

	Balance of(UUID reservationId, long total);

	/** Whether a submitted proof is still waiting for a staff decision. */
	boolean hasPendingReview(UUID reservationId);

	/** @param balance what is still due; negative when money is owed back */
	record Balance(long paid, long refunded, long adjustments, long balance) {

		public static Balance unpaid(long total) {
			return new Balance(0, 0, 0, total);
		}

	}

}
