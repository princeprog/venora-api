package com.venora.api.payment.application;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.venora.api.booking.application.ReservationBalances;
import com.venora.api.payment.domain.AdjustmentRepository;
import com.venora.api.payment.domain.PaymentAttempt;
import com.venora.api.payment.domain.PaymentAttemptRepository;
import com.venora.api.payment.domain.PaymentRepository;
import com.venora.api.payment.domain.Refund;
import com.venora.api.payment.domain.RefundRepository;

/**
 * Balance = charges + adjustments - verified payments + completed refunds. Proofs waiting for review add nothing;
 * a negative balance is money owed back.
 */
@Component
class Balances implements ReservationBalances {

	private final PaymentRepository payments;

	private final RefundRepository refunds;

	private final AdjustmentRepository adjustments;

	private final PaymentAttemptRepository attempts;

	Balances(PaymentRepository payments, RefundRepository refunds, AdjustmentRepository adjustments,
			PaymentAttemptRepository attempts) {
		this.payments = payments;
		this.refunds = refunds;
		this.adjustments = adjustments;
		this.attempts = attempts;
	}

	@Override
	public Balance of(UUID reservationId, long total) {
		long paid = payments.sumByReservation(reservationId);
		long refunded = refunds.sumByReservationAndState(reservationId, Refund.State.COMPLETED);
		long adjusted = adjustments.sumByReservation(reservationId);
		return new Balance(paid, refunded, adjusted, total + adjusted - paid + refunded);
	}

	@Override
	public boolean hasPendingReview(UUID reservationId) {
		return attempts.existsByReservationIdAndState(reservationId, PaymentAttempt.State.SUBMITTED);
	}

}
