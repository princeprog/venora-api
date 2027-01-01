package com.venora.api.payment.domain;

import java.util.UUID;

/** One booking's total from a grouped sum, so a list of bookings reads its money in one query. */
public interface ReservationSum {

	UUID getReservationId();

	long getAmount();

}
