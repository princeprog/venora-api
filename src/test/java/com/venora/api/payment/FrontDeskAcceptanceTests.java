package com.venora.api.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import com.venora.api.booking.application.HoldExpiry;
import com.venora.api.messaging.application.NotificationSender;
import com.venora.api.platform.application.OutboxDispatcher;
import com.venora.api.support.Fixtures.Person;
import com.venora.api.support.Fixtures.ReadyVenue;
import com.venora.api.support.IntegrationTest;

import jakarta.servlet.http.Cookie;
import tools.jackson.databind.JsonNode;

/**
 * Payments and the front desk (guide p. 24-25): proof in time, repeated payment, failed move, correction window,
 * escalation, check-in, no-show, cancellation with refunds, shifts, receipts, messages and the live calendar.
 */
class FrontDeskAcceptanceTests extends IntegrationTest {

	private static final String FRIDAY = "2027-03-05";

	private static final byte[] PNG = { (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13 };

	@Autowired
	HoldExpiry expiry;

	@Autowired
	OutboxDispatcher dispatcher;

	@Autowired
	NotificationSender sender;

	@Autowired
	MockMvc rawMvc;

	@Test
	void proofInMinute14KeepsTheSlotBlockedAndCollectsNothingUntilApproved() {
		ReadyVenue venue = fixtures.readyVenue("proof");
		JsonNode hold = fixtures.guestHold(venue, FRIDAY, "18:00", 60, "ana@example.com");
		UUID id = id(hold);

		clock.advance(Duration.ofMinutes(14));
		JsonNode attempt = expect(proof(token(hold), 30000, "GC-1001"), 201);
		assertThat(attempt.get("state").asString()).isEqualTo("submitted");
		assertThat(attempt.get("bookingState").asString()).isEqualTo("under_review");
		assertThat(attempt.get("late").asBoolean()).isFalse();
		assertThat(attempt.has("guestName") && !attempt.get("guestName").isNull()).isFalse();

		clock.advance(Duration.ofMinutes(5));
		expiry.expireDue();
		assertThat(state(id)).isEqualTo("under_review");
		JsonNode money = money(id, venue.owner().session());
		assertThat(money.get("paid").asLong()).isZero();
		assertThat(money.get("balance").asLong()).isEqualTo(60000);
		JsonNode day = api.body(api.get("/api/v1/spaces/" + venue.spaceId() + "/availability?date=" + FRIDAY
				+ "&durationMin=60", null));
		day.get("slots").forEach(s -> assertThat(s.get("start").asString()).isNotEqualTo("18:00"));
		assertThat(api.body(api.get("/api/v1/booking-links/" + token(hold) + "/payments", null)).get("paid").asLong())
			.isZero();

		UUID attemptId = UUID.fromString(attempt.get("id").asString());
		JsonNode reviewed = expect(api.post("/api/v1/payment-attempts/" + attemptId + "/review",
				Map.of("decision", "approve"), venue.owner().session()), 200);
		assertThat(reviewed.get("bookingState").asString()).isEqualTo("confirmed");
		assertThat(reviewed.get("receiptNo").asString()).isEqualTo("OR-000001");
		assertThat(money(id, venue.owner().session()).get("balance").asLong()).isEqualTo(30000);
		assertThat(api.post("/api/v1/payment-attempts/" + attemptId + "/review", Map.of("decision", "approve"),
				venue.owner().session())).hasStatus(409);
	}

	@Test
	void repeatedPaymentKeyPostsOnePaymentAndLeavesTheRestDue() {
		ReadyVenue venue = fixtures.readyVenue("repeat");
		JsonNode hold = fixtures.guestHold(venue, FRIDAY, "18:00", 120, "ben@example.com");
		assertThat(hold.get("total").asLong()).isEqualTo(120000);
		Cookie owner = venue.owner().session();
		openShift(venue, owner, 0);
		String key = UUID.randomUUID().toString();

		JsonNode first = expect(pay(id(hold), owner, "cash", 60000, null, key), 201);
		JsonNode again = expect(pay(id(hold), owner, "cash", 60000, null, key), 201);
		assertThat(again.get("paymentId").asString()).isEqualTo(first.get("paymentId").asString());
		assertThat(jdbc.sql("select count(*) from payment.payments").query(Long.class).single()).isEqualTo(1);
		JsonNode money = money(id(hold), owner);
		assertThat(money.get("paid").asLong()).isEqualTo(60000);
		assertThat(money.get("balance").asLong()).isEqualTo(60000);
		assertThat(state(id(hold))).isEqualTo("confirmed");
		assertThat(pay(id(hold), owner, "cash", 50000, null, key)).hasStatus(422);
		assertThat(pay(id(hold), owner, "cash", 70000, null, UUID.randomUUID().toString())).hasStatus(409);
	}

	@Test
	void failedMoveLeavesTheOriginalAndAPriceChangeNeedsConsent() {
		ReadyVenue venue = fixtures.readyVenue("move");
		Cookie owner = venue.owner().session();
		UUID first = confirmed(venue, "18:00", "GC-M1", "ana@example.com");
		confirmed(venue, "20:00", "GC-M2", "ben@example.com");

		JsonNode taken = expect(api.post("/api/v1/bookings/" + first + "/move", Map.of("date", FRIDAY, "start", "20:00"),
				owner), 409);
		assertThat(taken.get("code").asString()).isEqualTo("slot_taken");
		assertThat(jdbc.sql("select to_char(starts_at at time zone 'Asia/Manila', 'HH24:MI') from booking.reservations where id = :id")
			.param("id", first).query(String.class).single()).isEqualTo("18:00");
		assertThat(jdbc.sql("select count(*) from booking.allocations where reservation_id = :id and released_at is null")
			.param("id", first).query(Long.class).single()).isEqualTo(1);

		JsonNode moved = expect(api.post("/api/v1/bookings/" + first + "/move",
				Map.of("date", FRIDAY, "start", "19:00"), owner), 200);
		assertThat(moved.get("start").asString()).isEqualTo("19:00");

		JsonNode consent = expect(api.post("/api/v1/bookings/" + first + "/move",
				Map.of("date", FRIDAY, "start", "15:00"), owner), 409);
		assertThat(consent.get("code").asString()).isEqualTo("consent_required");
		assertThat(consent.get("difference").asLong()).isEqualTo(-15000);
		expect(api.post("/api/v1/bookings/" + first + "/move",
				Map.of("date", FRIDAY, "start", "15:00", "consent", true, "reason", "Guest asked"), owner), 200);
		JsonNode money = money(first, owner);
		assertThat(money.get("adjustments").asLong()).isEqualTo(-15000);
		assertThat(money.get("balance").asLong()).isEqualTo(15000);
	}

	@Test
	void rejectedProofGetsOneCorrectionWindowThenExpires() {
		ReadyVenue venue = fixtures.readyVenue("correct");
		Cookie owner = venue.owner().session();
		JsonNode hold = fixtures.guestHold(venue, FRIDAY, "18:00", 60, "ana@example.com");
		clock.advance(Duration.ofMinutes(2));
		UUID attempt = UUID.fromString(expect(proof(token(hold), 30000, "GC-C1"), 201).get("id").asString());

		expect(api.post("/api/v1/payment-attempts/" + attempt + "/review",
				Map.of("decision", "reject", "reason", "The amount does not match"), owner), 200);
		assertThat(state(id(hold))).isEqualTo("held");
		JsonNode guest = api.body(api.get("/api/v1/booking-links/" + token(hold) + "/payments", null));
		assertThat(guest.get("proofs").get(0).get("reason").asString()).isEqualTo("The amount does not match");

		clock.advance(Duration.ofMinutes(3));
		UUID second = UUID.fromString(expect(proof(token(hold), 30000, "GC-C2"), 201).get("id").asString());
		expect(api.post("/api/v1/payment-attempts/" + second + "/review",
				Map.of("decision", "reject", "reason", "Still wrong"), owner), 200);
		assertThat(state(id(hold))).isEqualTo("expired");
	}

	@Test
	void aCorrectionWindowThatLapsesExpiresTheHold() {
		ReadyVenue venue = fixtures.readyVenue("lapse");
		JsonNode hold = fixtures.guestHold(venue, FRIDAY, "18:00", 60, "ana@example.com");
		UUID attempt = UUID.fromString(expect(proof(token(hold), 30000, "GC-L1"), 201).get("id").asString());
		expect(api.post("/api/v1/payment-attempts/" + attempt + "/review",
				Map.of("decision", "reject", "reason", "Blurry"), venue.owner().session()), 200);
		clock.advance(Duration.ofMinutes(6));
		expiry.expireDue();
		assertThat(state(id(hold))).isEqualTo("expired");
	}

	@Test
	void anOverdueReviewIsRaisedToManagersOnce() {
		ReadyVenue venue = fixtures.readyVenue("overdue");
		JsonNode hold = fixtures.guestHold(venue, FRIDAY, "18:00", 60, "ana@example.com");
		expect(proof(token(hold), 30000, "GC-O1"), 201);
		clock.advance(Duration.ofMinutes(16));
		assertThat(expiry.escalateOverdueReviews()).isEqualTo(1);
		assertThat(expiry.escalateOverdueReviews()).isZero();
		assertThat(state(id(hold))).isEqualTo("under_review");
		dispatcher.dispatchPending();
		assertThat(jdbc.sql("select destination from messaging.notifications where template = 'review.overdue'")
			.query(String.class).list()).containsExactly(venue.owner().email());
	}

	@Test
	void checkInOpensAnHourBeforeAndCompletingNeedsAReasonForAnUnpaidBalance() {
		ReadyVenue venue = fixtures.readyVenue("checkin");
		Cookie owner = venue.owner().session();
		UUID id = confirmed(venue, "18:00", "GC-K1", "ana@example.com");

		clock.setManila("2027-03-05T16:30");
		owner = fixtures.signIn(venue.owner().email()).session();
		assertThat(api.body(api.post("/api/v1/bookings/" + id + "/check-in", Map.of(), owner)).get("code").asString())
			.isEqualTo("check_in_not_open");
		clock.setManila("2027-03-05T17:30");
		JsonNode in = expect(api.post("/api/v1/bookings/" + id + "/check-in", Map.of(), owner), 200);
		assertThat(in.get("alreadyCheckedIn").asBoolean()).isFalse();
		assertThat(in.get("booking").get("balance").asLong()).isEqualTo(30000);
		assertThat(expect(api.post("/api/v1/bookings/" + id + "/check-in", Map.of(), owner), 200)
			.get("alreadyCheckedIn").asBoolean()).isTrue();

		assertThat(api.post("/api/v1/bookings/" + id + "/complete", Map.of(), owner)).hasStatus(400);
		openShift(venue, owner, 0);
		expect(pay(id, owner, "cash", 30000, null, UUID.randomUUID().toString()), 201);
		assertThat(expect(api.post("/api/v1/bookings/" + id + "/complete", Map.of(), owner), 200).get("state")
			.asString()).isEqualTo("completed");
	}

	@Test
	void noShowAfterTheGracePeriodReleasesTheTimeAndKeepsTheDeposit() {
		ReadyVenue venue = fixtures.readyVenue("noshow");
		Cookie owner = venue.owner().session();
		UUID id = confirmed(venue, "18:00", "GC-N1", "ana@example.com");
		clock.setManila("2027-03-05T18:10");
		owner = fixtures.signIn(venue.owner().email()).session();
		assertThat(api.post("/api/v1/bookings/" + id + "/no-show", Map.of(), owner)).hasStatus(409);
		clock.setManila("2027-03-05T18:16");
		assertThat(expect(api.post("/api/v1/bookings/" + id + "/no-show", Map.of(), owner), 200).get("state").asString())
			.isEqualTo("no_show");
		assertThat(jdbc.sql("select count(*) from booking.allocations where reservation_id = :id and released_at is null")
			.param("id", id).query(Long.class).single()).isZero();
		assertThat(jdbc.sql("select count(*) from payment.refunds").query(Long.class).single()).isZero();
	}

	@Test
	void anEarlyCancellationOpensARefundThatAManagerApproves() {
		ReadyVenue venue = fixtures.readyVenue("refund");
		Cookie owner = venue.owner().session();
		Person rita = fixtures.staff(venue.venue(), "rita@example.com", "receptionist", List.of(venue.branchId()));
		UUID id = confirmed(venue, "18:00", "GC-R1", "ana@example.com");

		assertThat(api.post("/api/v1/bookings/" + id + "/cancel", Map.of("reason", "Guest asked", "waiveFee", true),
				rita.session())).hasStatus(403);
		JsonNode canceled = expect(api.post("/api/v1/bookings/" + id + "/cancel", Map.of("reason", "Guest asked"),
				rita.session()), 200);
		assertThat(canceled.get("fee").asLong()).isZero();
		assertThat(canceled.get("refundDue").asLong()).isEqualTo(30000);

		JsonNode refunds = expect(api.get("/api/v1/businesses/" + venue.id() + "/refunds", owner), 200);
		assertThat(refunds).hasSize(1);
		String refundId = refunds.get(0).get("id").asString();
		assertThat(refunds.get(0).get("amount").asLong()).isEqualTo(30000);
		assertThat(api.post("/api/v1/refunds/" + refundId + "/approve", Map.of(), rita.session())).hasStatus(403);
		expect(api.post("/api/v1/refunds/" + refundId + "/approve", Map.of("note", "Within policy"), owner), 200);
		assertThat(api.post("/api/v1/refunds/" + refundId + "/complete", Map.of(), rita.session(),
				Map.of("Idempotency-Key", UUID.randomUUID().toString()))).hasStatus(400);
		expect(api.post("/api/v1/refunds/" + refundId + "/complete", Map.of("reference", "GC-OUT-1"), rita.session(),
				Map.of("Idempotency-Key", UUID.randomUUID().toString())), 200);
		JsonNode money = money(id, owner);
		assertThat(money.get("refunded").asLong()).isEqualTo(30000);
		assertThat(money.get("balance").asLong()).isZero();
	}

	@Test
	void aLateCancellationKeepsTheDepositAsAFee() {
		ReadyVenue venue = fixtures.readyVenue("late");
		Cookie owner = venue.owner().session();
		UUID id = confirmed(venue, "18:00", "GC-F1", "ana@example.com");
		clock.setManila("2027-03-05T10:00");
		owner = fixtures.signIn(venue.owner().email()).session();
		JsonNode canceled = expect(api.post("/api/v1/bookings/" + id + "/cancel", Map.of("reason", "Rain"), owner), 200);
		assertThat(canceled.get("fee").asLong()).isEqualTo(30000);
		assertThat(canceled.get("refundDue").asLong()).isZero();
		assertThat(money(id, owner).get("balance").asLong()).isZero();
		assertThat(jdbc.sql("select count(*) from payment.refunds").query(Long.class).single()).isZero();
	}

	@Test
	void aShiftCloseComparesCountedCashAndNeedsANoteForADifference() {
		ReadyVenue venue = fixtures.readyVenue("shift");
		Cookie owner = venue.owner().session();
		JsonNode shift = openShift(venue, owner, 100000);
		JsonNode hold = fixtures.guestHold(venue, FRIDAY, "18:00", 60, "ana@example.com");
		JsonNode paid = expect(pay(id(hold), owner, "cash", 30000, null, UUID.randomUUID().toString()), 201);
		assertThat(paid.get("receiptNo").asString()).isEqualTo("OR-000001");
		JsonNode receipt = expect(api.get("/api/v1/payments/" + paid.get("paymentId").asString() + "/receipt", owner), 200);
		assertThat(receipt.get("details").get("guestName").asString()).isEqualTo("Guest ana@example.com");
		assertThat(receipt.get("details").get("balanceAfter").asLong()).isEqualTo(30000);

		JsonNode current = expect(api.get("/api/v1/businesses/" + venue.id() + "/shifts/current?branchId="
				+ venue.branchId(), owner), 200);
		assertThat(current.get("totals").get(0).get("expected").asLong()).isEqualTo(130000);

		String close = "/api/v1/shifts/" + shift.get("id").asString() + "/close";
		assertThat(api.post(close, Map.of("counts", List.of(Map.of("method", "cash", "counted", 125000))), owner))
			.hasStatus(400);
		JsonNode closed = expect(api.post(close, Map.of("counts",
				List.of(Map.of("method", "cash", "counted", 125000, "notes", "Gave change twice"))), owner), 200);
		assertThat(closed.get("status").asString()).isEqualTo("closed");
		assertThat(jdbc.sql("select count(*) from platform.outbox_events where topic = 'shift.difference'")
			.query(Long.class).single()).isEqualTo(1);
		assertThat(api.body(pay(id(hold), owner, "cash", 30000, null, UUID.randomUUID().toString())).get("code")
			.asString()).isEqualTo("no_open_shift");
		JsonNode second = expect(pay(id(hold), owner, "gcash", 30000, "GC-S2", UUID.randomUUID().toString()), 201);
		assertThat(second.get("receiptNo").asString()).isEqualTo("OR-000002");
	}

	@Test
	void guestMessagesHideThePrivateLinkAndTheLinkIsRemovedAfterSending() {
		ReadyVenue venue = fixtures.readyVenue("messages");
		JsonNode hold = fixtures.guestHold(venue, FRIDAY, "18:00", 60, "ana@example.com");
		dispatcher.dispatchPending();
		var row = jdbc.sql("select destination, body from messaging.notifications where template = 'booking.held'")
			.query((rs, n) -> new String[] { rs.getString(1), rs.getString(2) }).single();
		assertThat(row[0]).isEqualTo("ana@example.com");
		assertThat(row[1]).contains("[private link]").doesNotContain(token(hold));

		assertThat(sender.sendDue()).isEqualTo(1);
		assertThat(jdbc.sql("select state from messaging.notifications").query(String.class).single()).isEqualTo("sent");
		assertThat(jdbc.sql("select count(*) from messaging.delivery_attempts").query(Long.class).single()).isEqualTo(1);
		assertThat(jdbc.sql("select count(*) from platform.outbox_events where topic = 'booking.held' and payload->>'link' is not null")
			.query(Long.class).single()).isZero();
	}

	@Test
	void aGuestCancelsWithACodeAndRecoversALostLink() {
		ReadyVenue venue = fixtures.readyVenue("guest");
		JsonNode hold = fixtures.guestHold(venue, FRIDAY, "18:00", 60, "ana@example.com");
		expect(pay(id(hold), venue.owner().session(), "gcash", 30000, "GC-G1", UUID.randomUUID().toString()), 201);

		JsonNode other = fixtures.guestHold(venue, FRIDAY, "20:00", 60, "ben@example.com");
		String reference = other.get("reference").asString();
		codes.clear();
		JsonNode wrong = expect(api.post("/api/v1/booking-links/recover",
				Map.of("slug", "guest", "reference", reference, "destination", "eve@example.com"), null), 201);
		assertThat(codes.sentTo("eve@example.com")).isFalse();
		JsonNode right = expect(api.post("/api/v1/booking-links/recover",
				Map.of("slug", "guest", "reference", reference, "destination", "ben@example.com"), null), 201);
		assertThat(right.properties().size()).isEqualTo(wrong.properties().size());
		expect(api.post("/api/v1/contact-checks/" + right.get("id").asString() + "/verify",
				Map.of("code", codes.lastCode("ben@example.com")), null), 200);
		JsonNode recovered = expect(api.post("/api/v1/booking-links/recover/" + right.get("id").asString(),
				Map.of("reference", reference), null), 200);
		assertThat(api.get("/api/v1/booking-links/" + token(other), null)).hasStatus(404);
		assertThat(api.get("/api/v1/booking-links/" + recovered.get("linkToken").asString(), null)).hasStatus(200);

		JsonNode check = expect(api.post("/api/v1/booking-links/" + token(hold) + "/cancel-code", Map.of(), null), 201);
		expect(api.post("/api/v1/contact-checks/" + check.get("id").asString() + "/verify",
				Map.of("code", codes.lastCode("ana@example.com")), null), 200);
		JsonNode canceled = expect(api.post("/api/v1/booking-links/" + token(hold) + "/cancel",
				Map.of("contactCheckId", check.get("id").asString(), "reason", "Plans changed"), null), 200);
		assertThat(canceled.get("state").asString()).isEqualTo("canceled");
		assertThat(canceled.get("refundDue").asLong()).isEqualTo(30000);
	}

	@Test
	void proofAfterTheHoldEndedIsFlaggedAndApprovingItOpensARefundOwed() {
		ReadyVenue venue = fixtures.readyVenue("lateproof");
		JsonNode hold = fixtures.guestHold(venue, FRIDAY, "18:00", 60, "ana@example.com");
		clock.advance(Duration.ofMinutes(16));
		JsonNode attempt = expect(proof(token(hold), 30000, "GC-X1"), 201);
		assertThat(attempt.get("late").asBoolean()).isTrue();
		assertThat(attempt.get("bookingState").asString()).isEqualTo("expired");
		JsonNode reviewed = expect(api.post("/api/v1/payment-attempts/" + attempt.get("id").asString() + "/review",
				Map.of("decision", "approve"), venue.owner().session()), 200);
		assertThat(reviewed.get("bookingState").asString()).isEqualTo("expired");
		assertThat(jdbc.sql("select amount from payment.refunds where state = 'pending'").query(Long.class).list())
			.containsExactly(30000L);
	}

	@Test
	void aPartialDepositWaitsUntilAManagerMakesARecordedException() {
		ReadyVenue venue = fixtures.readyVenue("partial");
		Person rita = fixtures.staff(venue.venue(), "rita@example.com", "receptionist", List.of(venue.branchId()));
		JsonNode hold = fixtures.guestHold(venue, FRIDAY, "18:00", 60, "ana@example.com");
		JsonNode paid = expect(pay(id(hold), rita.session(), "gcash", 10000, "GC-P1", UUID.randomUUID().toString()), 201);
		assertThat(paid.get("bookingState").asString()).isEqualTo("under_review");
		assertThat(api.post("/api/v1/bookings/" + id(hold) + "/confirm-exception", Map.of("reason", "Regular"),
				rita.session())).hasStatus(403);
		assertThat(api.post("/api/v1/bookings/" + id(hold) + "/adjustments",
				Map.of("kind", "discount", "amount", -5000, "reason", "Regular"), rita.session())).hasStatus(403);
		expect(api.post("/api/v1/bookings/" + id(hold) + "/confirm-exception",
				Map.of("reason", "Regular guest, rest at the desk"), venue.owner().session()), 200);
		assertThat(state(id(hold))).isEqualTo("confirmed");
		assertThat(jdbc.sql("select count(*) from platform.activity_logs where action = 'booking.policy_exception'")
			.query(Long.class).single()).isEqualTo(1);
		expect(api.post("/api/v1/bookings/" + id(hold) + "/adjustments",
				Map.of("kind", "discount", "amount", -5000, "reason", "Regular"), venue.owner().session()), 201);
		assertThat(money(id(hold), venue.owner().session()).get("balance").asLong()).isEqualTo(45000);
	}

	@Test
	void theCalendarStreamPushesChangesOnlyToStaffOfTheBranch() throws Exception {
		ReadyVenue venue = fixtures.readyVenue("stream");
		Person stranger = fixtures.person("eve@example.com", "Eve");
		String uri = "/api/v1/businesses/" + venue.id() + "/calendar/stream?branchId=" + venue.branchId();
		assertThat(rawMvc.perform(get(uri).cookie(stranger.session()).accept(MediaType.TEXT_EVENT_STREAM))
			.andReturn().getResponse().getStatus()).isEqualTo(403);

		MvcResult stream = rawMvc.perform(get(uri).cookie(venue.owner().session()).accept(MediaType.TEXT_EVENT_STREAM))
			.andReturn();
		assertThat(stream.getRequest().isAsyncStarted()).isTrue();
		// Proxies (the web app's, nginx) must not compress or buffer the stream, or events arrive late.
		assertThat(stream.getResponse().getHeader("Cache-Control")).contains("no-transform");
		assertThat(stream.getResponse().getHeader("X-Accel-Buffering")).isEqualTo("no");
		expect(api.post("/api/v1/businesses/" + venue.id() + "/blocks", Map.of("branchId", venue.branchId(),
				"spaceIds", List.of(venue.spaceId()), "startsAt", "2027-03-06T08:00", "endsAt", "2027-03-06T10:00",
				"reason", "Floor repair"), venue.owner().session()), 201);
		dispatcher.dispatchPending();
		String content = stream.getResponse().getContentAsString();
		assertThat(content).contains("event:calendar").contains("block.created");

		JsonNode day = expect(api.get("/api/v1/businesses/" + venue.id() + "/calendar?branchId=" + venue.branchId()
				+ "&date=2027-03-06", venue.owner().session()), 200);
		assertThat(day.get("spaces").get(0).get("closures")).hasSize(1);
	}

	private UUID confirmed(ReadyVenue venue, String start, String reference, String email) {
		JsonNode hold = fixtures.guestHold(venue, FRIDAY, start, 60, email);
		JsonNode paid = expect(pay(id(hold), venue.owner().session(), "gcash", hold.get("deposit").asLong(), reference,
				UUID.randomUUID().toString()), 201);
		assertThat(paid.get("bookingState").asString()).isEqualTo("confirmed");
		return id(hold);
	}

	private JsonNode openShift(ReadyVenue venue, Cookie session, long cash) {
		return expect(api.post("/api/v1/businesses/" + venue.id() + "/shifts",
				Map.of("branchId", venue.branchId(), "openingCash", cash), session), 201);
	}

	private MvcTestResult pay(UUID reservationId, Cookie session, String method, long amount, String reference,
			String key) {
		Map<String, Object> body = new HashMap<>();
		body.put("method", method);
		body.put("amount", amount);
		body.put("reference", reference);
		return api.post("/api/v1/bookings/" + reservationId + "/payments", body, session, Map.of("Idempotency-Key", key));
	}

	private MvcTestResult proof(String token, long amount, String reference) {
		return mvc.post()
			.uri("/api/v1/checkout/" + token + "/proofs")
			.multipart()
			.file(new MockMultipartFile("file", "proof.png", "image/png", PNG))
			.param("method", "gcash")
			.param("amount", String.valueOf(amount))
			.param("reference", reference)
			.header("Idempotency-Key", UUID.randomUUID().toString())
			.with(csrf())
			.exchange();
	}

	private JsonNode money(UUID reservationId, Cookie session) {
		return expect(api.get("/api/v1/bookings/" + reservationId + "/money", session), 200);
	}

	private String state(UUID reservationId) {
		return jdbc.sql("select state from booking.reservations where id = :id")
			.param("id", reservationId)
			.query(String.class)
			.single();
	}

	private JsonNode expect(MvcTestResult result, int status) {
		int actual = result.getResponse().getStatus();
		if (actual != status) {
			throw new AssertionError("Expected " + status + " but got " + actual + ": " + api.body(result));
		}
		return api.body(result);
	}

	private static UUID id(JsonNode hold) {
		return UUID.fromString(hold.get("reservationId").asString());
	}

	private static String token(JsonNode hold) {
		return hold.get("linkToken").asString();
	}

}
