package com.venora.api.booking.application;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.booking.application.AvailabilityService.Slot;
import com.venora.api.booking.application.BookingSpaces.Ctx;
import com.venora.api.booking.application.HoldService.Claim;
import com.venora.api.booking.application.HoldService.Guest;
import com.venora.api.booking.application.QuoteService.QuoteInput;
import com.venora.api.booking.application.QuoteService.QuoteView;
import com.venora.api.booking.domain.QuoteRepository;
import com.venora.api.booking.domain.Reservation;
import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.security.CurrentUser;
import com.venora.api.shared.json.TimeJson;
import com.venora.api.venue.application.PolicyService.PolicyView;

/**
 * The setup test: a guest hold and then a walk-in for the same hour, run through the real booking path and rolled
 * back. It passes when the quote works, the hold succeeds and the walk-in is refused.
 */
@Service
public class TestBookingService {

	static final String PASSED = "setup.test_booking_passed";

	private static final int SEARCH_DAYS = 14;

	private final BookingSpaces spaces;

	private final AvailabilityService availability;

	private final QuoteService quoteService;

	private final QuoteRepository quotes;

	private final HoldService holds;

	private final BusinessAccess access;

	private final ActivityRecorder activity;

	private final TransactionTemplate rolledBack;

	private final TransactionTemplate tx;

	private final Clock clock;

	TestBookingService(BookingSpaces spaces, AvailabilityService availability, QuoteService quoteService,
			QuoteRepository quotes, HoldService holds, BusinessAccess access, ActivityRecorder activity,
			PlatformTransactionManager transactions, Clock clock) {
		this.spaces = spaces;
		this.availability = availability;
		this.quoteService = quoteService;
		this.quotes = quotes;
		this.holds = holds;
		this.access = access;
		this.activity = activity;
		this.rolledBack = new TransactionTemplate(transactions);
		this.tx = new TransactionTemplate(transactions);
		this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.clock = clock;
	}

	public TestResult run(UUID businessId, UUID spaceId) {
		TestResult result = rolledBack.execute(status -> {
			status.setRollbackOnly();
			access.require(businessId, Permissions.VENUE_MANAGE);
			Ctx ctx = spaces.loadAsStaff(spaceId);
			if (!ctx.businessId().equals(businessId)) {
				throw ApiException.notFound("Space");
			}
			Ctx asGuest = new Ctx(ctx.space(), ctx.branch(), ctx.business(), false);
			LocalDate today = LocalDate.now(clock.withZone(ctx.zone()));
			for (int d = 0; d < SEARCH_DAYS; d++) {
				LocalDate date = today.plusDays(d);
				PolicyView policy = availability.policyOn(asGuest, date).orElse(null);
				if (policy == null) {
					continue;
				}
				List<Slot> free = availability.free(asGuest, policy, date, policy.minDurationMin());
				if (!free.isEmpty()) {
					return attempt(asGuest, date, TimeJson.parse(free.getFirst().start()), policy.minDurationMin());
				}
			}
			return TestResult.failed(spaceId, "No open time in the next two weeks. Check hours, rules and closures.");
		});
		if (result.passed()) {
			tx.executeWithoutResult(status -> activity.record(businessId, PASSED, "space", spaceId, null,
					Map.of("startsAt", result.startsAt().toString(), "total", result.total()), null));
		}
		return result;
	}

	private TestResult attempt(Ctx guestCtx, LocalDate date, LocalTime start, int duration) {
		QuoteInput input = new QuoteInput(guestCtx.space().id(), date, start, duration, List.of());
		QuoteView quote = quoteService.create(guestCtx, input);
		holds.claim(new Claim(quotes.findById(quote.id()).orElseThrow(), Reservation.Source.ONLINE,
				new Guest("Test guest", "test-guest@venora.invalid", null, true), CurrentUser.id(), null,
				"Setup test, rolled back", true));
		Ctx deskCtx = new Ctx(guestCtx.space(), guestCtx.branch(), guestCtx.business(), true);
		try {
			QuoteView walkIn = quoteService.create(deskCtx, input);
			holds.claim(new Claim(quotes.findById(walkIn.id()).orElseThrow(), Reservation.Source.WALK_IN,
					new Guest("Test walk-in", null, "+639000000000", false), CurrentUser.id(), null,
					"Setup test, rolled back", true));
			return TestResult.failed(guestCtx.space().id(), "A walk-in could book the hour the guest held.");
		}
		catch (ApiException ex) {
			if (!"slot_taken".equals(ex.code())) {
				throw ex;
			}
		}
		return new TestResult(true, guestCtx.space().id(), guestCtx.space().name(), date, start, quote.end(),
				quote.startsAt(), quote.total(), quote.deposit(), "held", "refused",
				"The guest held the slot and the walk-in was refused.");
	}

	public record TestResult(boolean passed, UUID spaceId, String spaceName, LocalDate date, LocalTime start,
			LocalTime end, java.time.Instant startsAt, long total, long deposit, String guestHold, String walkIn,
			String message) {

		static TestResult failed(UUID spaceId, String message) {
			return new TestResult(false, spaceId, null, null, null, null, null, 0, 0, null, null, message);
		}

	}

}
