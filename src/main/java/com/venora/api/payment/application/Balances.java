package com.venora.api.payment.application;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.venora.api.booking.application.ReservationBalances;
import com.venora.api.payment.domain.AdjustmentRepository;
import com.venora.api.payment.domain.PaymentAttempt;
import com.venora.api.payment.domain.PaymentAttemptRepository;
import com.venora.api.payment.domain.PaymentRepository;
import com.venora.api.payment.domain.Refund;
import com.venora.api.payment.domain.RefundRepository;
import com.venora.api.payment.domain.ReservationSum;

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
	public Map<UUID, Balance> of(Map<UUID, Long> totals) {
		if (totals.isEmpty()) {
			return Map.of();
		}
		Map<UUID, Long> paid = sums(payments.sumByReservations(totals.keySet()));
		Map<UUID, Long> refunded = sums(refunds.sumByReservationsAndState(totals.keySet(), Refund.State.COMPLETED));
		Map<UUID, Long> adjusted = sums(adjustments.sumByReservations(totals.keySet()));
		Map<UUID, Balance> result = new HashMap<>();
		totals.forEach((id, total) -> {
			long p = paid.getOrDefault(id, 0L);
			long r = refunded.getOrDefault(id, 0L);
			long a = adjusted.getOrDefault(id, 0L);
			result.put(id, new Balance(p, r, a, total + a - p + r));
		});
		return result;
	}

	private static Map<UUID, Long> sums(List<ReservationSum> rows) {
		return rows.stream().collect(Collectors.toMap(ReservationSum::getReservationId, ReservationSum::getAmount));
	}

	@Override
	public boolean hasPendingReview(UUID reservationId) {
		return attempts.existsByReservationIdAndState(reservationId, PaymentAttempt.State.SUBMITTED);
	}

}
