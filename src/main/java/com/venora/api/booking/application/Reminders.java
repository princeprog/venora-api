package com.venora.api.booking.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.booking.domain.Reservation;
import com.venora.api.booking.domain.ReservationRepository;

/**
 * The guest's reminder, 24 hours before a confirmed booking, once. Bookings made less than a day ahead get none:
 * their confirmation just arrived.
 */
@Service
public class Reminders {

	static final Duration AHEAD = Duration.ofHours(24);

	private final ReservationRepository reservations;

	private final BookingNotices notices;

	private final Clock clock;

	Reminders(ReservationRepository reservations, BookingNotices notices, Clock clock) {
		this.reservations = reservations;
		this.notices = notices;
		this.clock = clock;
	}

	@Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT25S")
	public void run() {
		sendDue();
	}

	@Transactional
	public int sendDue() {
		Instant now = clock.instant();
		List<Reservation> due = reservations.lockDueReminders(now, now.plus(AHEAD), (int) AHEAD.toHours());
		for (Reservation r : due) {
			r.markReminded(now);
			Map<String, Object> extra = new HashMap<>();
			extra.put("checkInCode", CheckInCodes.of(r));
			notices.announce(r, "booking.reminder", extra);
		}
		return due.size();
	}

}
