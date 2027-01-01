package com.venora.api.payment.application;

import java.util.UUID;

/**
 * Published inside the payment transaction for modules that keep their own records of a payment (split shares).
 * Listeners run synchronously in the same transaction.
 */
public final class PaymentEvents {

	private PaymentEvents() {
	}

	/** Staff decided on a proof; {@code paymentId} is the one payment posted when approved. */
	public record AttemptReviewed(UUID businessId, UUID attemptId, UUID reservationId, UUID paymentId,
			boolean approved) {
	}

}
