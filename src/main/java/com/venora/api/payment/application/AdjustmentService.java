package com.venora.api.payment.application;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.application.AccessContext;
import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.booking.application.BookingEvents;
import com.venora.api.booking.application.BookingLifecycle;
import com.venora.api.booking.application.BookingLifecycle.BookingRef;
import com.venora.api.payment.domain.Adjustment;
import com.venora.api.payment.domain.AdjustmentRepository;
import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.shared.error.ApiException;

/**
 * Charges added or removed after the quote. Moves, extensions and cancellations post them through booking events;
 * staff add extras, and managers add discounts, fees and corrections, each with a reason.
 */
@Service
public class AdjustmentService {

	private final AdjustmentRepository adjustments;

	private final BookingLifecycle lifecycle;

	private final BusinessAccess access;

	private final ActivityRecorder activity;

	private final Clock clock;

	AdjustmentService(AdjustmentRepository adjustments, BookingLifecycle lifecycle, BusinessAccess access,
			ActivityRecorder activity, Clock clock) {
		this.adjustments = adjustments;
		this.lifecycle = lifecycle;
		this.access = access;
		this.activity = activity;
		this.clock = clock;
	}

	@EventListener
	void onAdjusted(BookingEvents.Adjusted e) {
		Adjustment.Kind kind = Adjustment.Kind.of(e.kind());
		if (kind == null || e.amount() == 0) {
			throw new IllegalArgumentException("Unknown adjustment " + e.kind());
		}
		adjustments.save(new Adjustment(e.businessId(), e.reservationId(), e.approvedBy(), e.changeId(), kind,
				e.amount(), e.reason(), clock.instant()));
	}

	@Transactional
	public AdjustmentView add(UUID reservationId, String kindText, long amount, String reason) {
		BookingRef ref = lifecycle.lock(reservationId);
		Adjustment.Kind kind = Adjustment.Kind.of(kindText);
		if (kind == null || !(kind == Adjustment.Kind.EXTRA || kind == Adjustment.Kind.DISCOUNT
				|| kind == Adjustment.Kind.FEE || kind == Adjustment.Kind.CORRECTION)) {
			throw ApiException.invalidField("kind", "Choose extra, discount, fee or correction.");
		}
		AccessContext ctx = access.require(ref.businessId(),
				kind == Adjustment.Kind.EXTRA ? Permissions.BOOKINGS_MANAGE : Permissions.BOOKINGS_OVERRIDE_POLICY,
				ref.branchId());
		boolean signOk = switch (kind) {
			case DISCOUNT -> amount < 0;
			case EXTRA, FEE -> amount > 0;
			default -> amount != 0;
		};
		if (!signOk) {
			throw ApiException.invalidField("amount",
					kind == Adjustment.Kind.DISCOUNT ? "A discount is a negative amount." : "Enter a positive amount.");
		}
		if (reason == null || reason.isBlank()) {
			throw ApiException.invalidField("reason", "Give a reason for the change.");
		}
		if (ref.ended()) {
			throw ApiException.conflict("invalid_state", "This booking is " + ref.state() + ".");
		}
		Adjustment saved = adjustments.save(new Adjustment(ref.businessId(), ref.id(), ctx.userId(), null, kind, amount,
				reason.strip(), clock.instant()));
		activity.record(ref.businessId(), "adjustment.added", "reservation", ref.id(), null,
				Map.of("kind", kind.value(), "amount", amount), reason.strip());
		lifecycle.balanceChanged(ref.id(), "booking.adjusted", Map.of("kind", kind.value(), "amount", amount));
		return view(saved);
	}

	static AdjustmentView view(Adjustment a) {
		return new AdjustmentView(a.getId(), a.getKind().value(), a.getAmount(), a.getReason(), a.getChangeId(),
				a.getPostedAt());
	}

	public record AdjustmentView(UUID id, String kind, long amount, String reason, UUID changeId, Instant postedAt) {
	}

}
