package com.venora.api.booking.application;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import com.venora.api.customer.application.VoucherService;

/**
 * Keeps voucher uses in step with the booking, in the booking's transaction: a confirmed booking's use counts for
 * good; an expired hold or a booking canceled before confirmation gives its use back. A use that already counted
 * stays counted when the booking is canceled later.
 */
@Component
class VoucherSync {

	private final VoucherService vouchers;

	VoucherSync(VoucherService vouchers) {
		this.vouchers = vouchers;
	}

	@EventListener
	void on(BookingEvents.Confirmed event) {
		vouchers.markUsed(event.reservationId());
	}

	@EventListener
	void on(BookingEvents.Canceled event) {
		vouchers.release(event.reservationId());
	}

	@EventListener
	void on(BookingEvents.Expired event) {
		vouchers.release(event.reservationId());
	}

}
