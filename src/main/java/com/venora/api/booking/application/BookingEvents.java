package com.venora.api.booking.application;

import java.util.UUID;

/**
 * Published inside the booking transaction for modules that keep their own records (payments keep adjustments and
 * refunds). Listeners run synchronously in the same transaction.
 */
public final class BookingEvents {

	private BookingEvents() {
	}

	/** A charge changed: repricing, extra time, a cancellation reversal, a fee, a discount or a correction. */
	public record Adjusted(UUID businessId, UUID reservationId, UUID changeId, String kind, long amount, String reason,
			UUID approvedBy) {
	}

	/** Verified funds now cover the deposit, or a manager confirmed it as an exception. */
	public record Confirmed(UUID businessId, UUID reservationId) {
	}

	/** Canceled; {@code refundDue} is verified money to return to the payer. */
	public record Canceled(UUID businessId, UUID reservationId, long refundDue, String reason, UUID actorId) {
	}

	/** Expired without confirmation; any verified money becomes a refund owed. */
	public record Expired(UUID businessId, UUID reservationId) {
	}

}
