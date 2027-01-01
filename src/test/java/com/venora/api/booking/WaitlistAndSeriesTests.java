package com.venora.api.booking;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import com.venora.api.booking.application.HoldExpiry;
import com.venora.api.booking.application.WaitlistService;
import com.venora.api.platform.application.OutboxDispatcher;
import com.venora.api.support.Fixtures.ReadyVenue;
import com.venora.api.support.IntegrationTest;

import jakarta.servlet.http.Cookie;
import tools.jackson.databind.JsonNode;

/** Release 2 acceptance tests (p. 24-25): the waiting-list timeout and a repeat booking with a closed date. */
class WaitlistAndSeriesTests extends IntegrationTest {

	private static final String WEDNESDAY = "2027-03-03";

	@Autowired
	HoldExpiry expiry;

	@Autowired
	OutboxDispatcher dispatcher;

	@Autowired
	WaitlistService waitlist;

	@Test
	void oneExclusiveTenMinuteOfferThenOnlyTheNextGuestCanAccept() {
		ReadyVenue venue = fixtures.readyVenue("waitlist");
		Cookie owner = venue.owner().session();
		fixtures.guestHold(venue, WEDNESDAY, "18:00", 60, "ana@example.com");

		assertThat(code(join(venue, "ben@example.com", "20:00"), 409)).isEqualTo("slot_available");
		JsonNode ben = expect(join(venue, "ben@example.com", "18:00"), 201);
		clock.advance(Duration.ofMinutes(1));
		JsonNode cara = expect(join(venue, "cara@example.com", "18:00"), 201);
		assertThat(ben.get("entry").get("position").asLong()).isEqualTo(1);
		assertThat(cara.get("entry").get("position").asLong()).isEqualTo(2);
		assertThat(code(join(venue, "ben@example.com", "18:00"), 409)).isEqualTo("already_waiting");

		// Ana's unpaid hold lapses: the time goes to Ben alone, for 10 minutes, and stays blocked for everyone else.
		clock.advance(Duration.ofMinutes(15));
		assertThat(expiry.expireDue()).isEqualTo(1);
		dispatcher.dispatchPending();
		String benOffer = offerToken("ben@example.com");
		JsonNode offer = expect(api.get("/api/v1/waitlist-offers/" + benOffer, null), 200);
		assertThat(offer.get("state").asString()).isEqualTo("offered");
		assertThat(Instant.parse(offer.get("expiresAt").asString()))
			.isEqualTo(clock.instant().plus(Duration.ofMinutes(10)));
		assertThat(offer.get("deposit").asLong()).isEqualTo(22500);
		assertThat(offers("cara@example.com")).isZero();
		assertThat(startTimes(venue, WEDNESDAY)).doesNotContain("18:00").contains("19:00");
		assertThat(code(fixtures.quote(venue.spaceId(), WEDNESDAY, "18:00", 60), 409)).isEqualTo("slot_taken");
		JsonNode day = expect(api.get("/api/v1/businesses/" + venue.id() + "/calendar?branchId=" + venue.branchId()
				+ "&date=" + WEDNESDAY, owner), 200);
		assertThat(day.get("spaces").get(0).get("offers").get(0).get("guestName").asString())
			.isEqualTo("Guest ben@example.com");
		JsonNode caraEntry = expect(api.get("/api/v1/waitlist-entries/" + cara.get("token").asString(), null), 200);
		assertThat(caraEntry.get("state").asString()).isEqualTo("waiting");

		// Ben does not answer in time; a late answer cannot reclaim the time.
		clock.advance(Duration.ofMinutes(10));
		assertThat(code(accept(benOffer, "ben-accept-1"), 409)).isEqualTo("offer_expired");
		assertThat(waitlist.expireOffers()).isEqualTo(1);
		assertThat(code(accept(benOffer, "ben-accept-2"), 409)).isEqualTo("offer_closed");
		JsonNode benEntry = expect(api.get("/api/v1/waitlist-entries/" + ben.get("token").asString(), null), 200);
		assertThat(benEntry.get("state").asString()).isEqualTo("lapsed");

		// Cara, next in line, gets the offer and turns it into a payment hold without the time ever opening.
		String caraOffer = offerToken("cara@example.com");
		assertThat(startTimes(venue, WEDNESDAY)).doesNotContain("18:00");
		JsonNode hold = expect(accept(caraOffer, "cara-accept-1"), 201);
		assertThat(hold.get("state").asString()).isEqualTo("held");
		assertThat(hold.get("amountDueNow").asLong()).isEqualTo(22500);
		JsonNode again = expect(accept(caraOffer, "cara-accept-1"), 201);
		assertThat(again.get("reference").asString()).isEqualTo(hold.get("reference").asString());
		assertThat(code(api.post("/api/v1/waitlist-offers/" + caraOffer + "/decline", Map.of(), null), 409))
			.isEqualTo("offer_closed");
		assertThat(startTimes(venue, WEDNESDAY)).doesNotContain("18:00");

		JsonNode booking = expect(api.get("/api/v1/businesses/" + venue.id() + "/reservations/"
				+ hold.get("reservationId").asString(), owner), 200);
		assertThat(booking.get("source").asString()).isEqualTo("waitlist");
		assertThat(booking.get("customer").get("email").asString()).isEqualTo("cara@example.com");
		String queue = "/api/v1/businesses/" + venue.id() + "/waitlist?branchId=" + venue.branchId();
		assertThat(expect(api.get(queue, owner), 200)).isEmpty();
		List<String> states = new ArrayList<>();
		expect(api.get(queue + "&includeClosed=true", owner), 200).forEach(e -> states.add(e.get("state").asString()));
		assertThat(states).containsExactlyInAnyOrder("lapsed", "booked");
	}

	@Test
	void aDeclinedOfferPassesOnAtOnceAndAClosedRequestFreesTheTime() {
		ReadyVenue venue = fixtures.readyVenue("waitlist-decline");
		Cookie owner = venue.owner().session();
		JsonNode ana = fixtures.guestHold(venue, WEDNESDAY, "18:00", 60, "ana@example.com");
		expect(join(venue, "ben@example.com", "18:00"), 201);
		clock.advance(Duration.ofMinutes(1));
		JsonNode desk = expect(api.post("/api/v1/businesses/" + venue.id() + "/waitlist",
				Map.of("spaceId", venue.spaceId(), "date", WEDNESDAY, "start", "18:00", "durationMin", 60, "name",
						"Dan", "email", "dan@example.com", "note", "Called the desk"),
				owner), 201);
		assertThat(desk.get("entry").get("position").asLong()).isEqualTo(2);

		// Staff cancel Ana's booking; the outbox hands the time to Ben.
		expect(api.post("/api/v1/bookings/" + ana.get("reservationId").asString() + "/cancel",
				Map.of("reason", "Guest called"), owner), 200);
		dispatcher.dispatchPending();
		String benOffer = offerToken("ben@example.com");

		// Ben declines: Dan's offer is made in the same step.
		JsonNode declined = expect(api.post("/api/v1/waitlist-offers/" + benOffer + "/decline", Map.of(), null), 200);
		assertThat(declined.get("state").asString()).isEqualTo("declined");
		assertThat(offers("dan@example.com")).isEqualTo(1);
		JsonNode queue = expect(api.get("/api/v1/businesses/" + venue.id() + "/waitlist?branchId=" + venue.branchId(),
				owner), 200);
		assertThat(queue).hasSize(1);
		assertThat(queue.get(0).get("state").asString()).isEqualTo("offered");
		assertThat(queue.get(0).get("note").asString()).isEqualTo("Called the desk");
		assertThat(queue.get(0).get("addedBy").asString()).isEqualTo("staff");

		// Staff close Dan's request: the offer is withdrawn and the time is public again.
		expect(api.post("/api/v1/businesses/" + venue.id() + "/waitlist/" + queue.get(0).get("id").asString()
				+ "/cancel", Map.of("reason", "Found another court"), owner), 200);
		assertThat(startTimes(venue, WEDNESDAY)).contains("18:00");
		assertThat(code(accept(offerToken("dan@example.com"), "dan-accept-1"), 409)).isEqualTo("offer_closed");
	}

	@Test
	void aRequestWhoseTimeStartsWithoutOpeningLapses() {
		ReadyVenue venue = fixtures.readyVenue("waitlist-lapse");
		JsonNode ana = fixtures.guestHold(venue, WEDNESDAY, "18:00", 60, "ana@example.com");
		jdbc.sql("update booking.reservations set state = 'confirmed', hold_until = null where id = :id")
			.param("id", UUID.fromString(ana.get("reservationId").asString()))
			.update();
		JsonNode ben = expect(join(venue, "ben@example.com", "18:00"), 201);

		clock.setManila(WEDNESDAY + "T18:00");
		assertThat(waitlist.offerOpenings()).isZero();
		JsonNode entry = expect(api.get("/api/v1/waitlist-entries/" + ben.get("token").asString(), null), 200);
		assertThat(entry.get("state").asString()).isEqualTo("lapsed");
		assertThat(offers("ben@example.com")).isZero();
	}

	@Test
	void waitingListsAndRepeatBookingsNeedTheProfessionalPlan() {
		ReadyVenue venue = fixtures.readyVenue("starter-venue", "starter");
		fixtures.guestHold(venue, WEDNESDAY, "18:00", 60, "ana@example.com");
		assertThat(code(join(venue, "ben@example.com", "18:00"), 409)).isEqualTo("plan_feature_required");
		assertThat(code(api.post("/api/v1/series/preview", pattern(venue, "2027-03-24"), null), 409))
			.isEqualTo("plan_feature_required");
	}

	@Test
	void oneClosedDateInFourShowsBeforeBookingAndTheOtherThreeCanBeBooked() {
		ReadyVenue venue = fixtures.readyVenue("series");
		Cookie owner = venue.owner().session();
		expect(api.post("/api/v1/businesses/" + venue.id() + "/branches/" + venue.branchId() + "/exceptions",
				Map.of("localDate", "2027-03-17", "closed", true, "reason", "Town fiesta"), owner), 201);

		JsonNode preview = expect(api.post("/api/v1/series/preview", pattern(venue, "2027-03-24"), null), 200);
		List<String> dates = new ArrayList<>();
		preview.get("dates").forEach(d -> dates.add(d.get("date").asString() + " " + d.get("available").asBoolean()
				+ (d.get("available").asBoolean() ? "" : " " + d.get("reason").asString())));
		assertThat(dates).containsExactly("2027-03-03 true", "2027-03-10 true", "2027-03-17 false closed",
				"2027-03-24 true");
		assertThat(preview.get("availableCount").asLong()).isEqualTo(3);
		assertThat(preview.get("availableTotal").asLong()).isEqualTo(135000);
		assertThat(preview.get("availableDeposit").asLong()).isEqualTo(67500);
		// Nothing is reserved by a preview.
		assertThat(startTimes(venue, WEDNESDAY)).contains("19:00");

		UUID checkId = fixtures.verifiedEmail(venue.slug(), "team@example.com");
		var withClosed = bookSeries(venue, checkId, List.of("2027-03-03", "2027-03-17"), "series-key-1");
		assertThat(code(withClosed, 409)).isEqualTo("series_conflict");
		assertThat(api.body(withClosed).get("conflicts").get(0).get("date").asString()).isEqualTo("2027-03-17");
		assertThat(startTimes(venue, WEDNESDAY)).contains("19:00");

		JsonNode booked = expect(bookSeries(venue, checkId, List.of("2027-03-03", "2027-03-10", "2027-03-24"),
				"series-key-2"), 201);
		assertThat(booked.get("bookings")).hasSize(3);
		assertThat(booked.get("dueNow").asLong()).isEqualTo(67500);
		List<String> references = new ArrayList<>();
		booked.get("bookings").forEach(b -> {
			assertThat(b.get("state").asString()).isEqualTo("held");
			assertThat(b.get("deposit").asLong()).isEqualTo(22500);
			references.add(b.get("reference").asString());
		});
		assertThat(references).doesNotHaveDuplicates();
		assertThat(startTimes(venue, WEDNESDAY)).doesNotContain("19:00");

		String seriesId = booked.get("seriesId").asString();
		JsonNode series = expect(api.get("/api/v1/businesses/" + venue.id() + "/series/" + seriesId, owner), 200);
		assertThat(series.get("bookings")).hasSize(3);
		series.get("bookings").forEach(b -> {
			assertThat(b.get("source").asString()).isEqualTo("series");
			assertThat(b.get("balance").asLong()).isEqualTo(45000);
			assertThat(b.get("seriesId").asString()).isEqualTo(seriesId);
		});

		// The guest cancels the second date and the later ones through its private link; the first stays.
		String secondToken = booked.get("bookings").get(1).get("linkToken").asString();
		JsonNode guestView = expect(api.get("/api/v1/booking-links/" + secondToken, null), 200);
		assertThat(guestView.get("repeat").asBoolean()).isTrue();
		assertThat(guestView.get("laterInSeries").asInt()).isEqualTo(1);
		JsonNode code = expect(api.post("/api/v1/booking-links/" + secondToken + "/cancel-code", Map.of(), null), 201);
		expect(api.post("/api/v1/contact-checks/" + code.get("id").asString() + "/verify",
				Map.of("code", codes.lastCode("team@example.com")), null), 200);
		JsonNode canceled = expect(api.post("/api/v1/booking-links/" + secondToken + "/cancel",
				Map.of("contactCheckId", code.get("id").asString(), "andLaterDates", true), null), 200);
		assertThat(canceled.get("alsoCanceled").get(0).asString()).isEqualTo(references.get(2));
		List<String> states = new ArrayList<>();
		expect(api.get("/api/v1/businesses/" + venue.id() + "/series/" + seriesId, owner), 200).get("bookings")
			.forEach(b -> states.add(b.get("state").asString()));
		assertThat(states).containsExactly("held", "canceled", "canceled");
	}

	@Test
	void theDeskMovesAndCancelsThisAndFutureDatesOnly() {
		ReadyVenue venue = fixtures.readyVenue("series-desk");
		Cookie owner = venue.owner().session();
		String base = "/api/v1/businesses/" + venue.id() + "/series";
		JsonNode booked = expect(api.post(base, Map.ofEntries(Map.entry("spaceId", venue.spaceId()),
				Map.entry("date", WEDNESDAY), Map.entry("untilDate", "2027-03-24"), Map.entry("start", "19:00"),
				Map.entry("durationMin", 60),
				Map.entry("dates", List.of("2027-03-03", "2027-03-10", "2027-03-17", "2027-03-24")),
				Map.entry("name", "Tuesday league"), Map.entry("phone", "0917 555 0199")), owner,
				Map.of("Idempotency-Key", "desk-series-1")), 201);
		String seriesId = booked.get("seriesId").asString();
		List<String> ids = new ArrayList<>();
		booked.get("bookings").forEach(b -> ids.add(b.get("reservationId").asString()));

		// Another guest holds 20:00 on the last date: moving the series there fails and changes nothing.
		fixtures.guestHold(venue, "2027-03-24", "20:00", 60, "ana@example.com");
		var blocked = api.post(base + "/" + seriesId + "/move",
				Map.of("fromReservationId", ids.get(1), "start", "20:00", "reason", "Later start"), owner);
		assertThat(code(blocked, 409)).isEqualTo("slot_taken");
		assertThat(starts(owner, venue, seriesId)).containsExactly("19:00", "19:00", "19:00", "19:00");

		JsonNode moved = expect(api.post(base + "/" + seriesId + "/move",
				Map.of("fromReservationId", ids.get(1), "start", "17:00", "reason", "Earlier start"), owner), 200);
		assertThat(moved.get("bookings")).hasSize(4);
		assertThat(starts(owner, venue, seriesId)).containsExactly("19:00", "17:00", "17:00", "17:00");

		JsonNode canceled = expect(api.post(base + "/" + seriesId + "/cancel",
				Map.of("fromReservationId", ids.get(2), "reason", "League ended"), owner), 200);
		List<String> states = new ArrayList<>();
		canceled.get("bookings").forEach(b -> states.add(b.get("state").asString()));
		assertThat(states).containsExactly("held", "held", "canceled", "canceled");
		assertThat(canceled.get("state").asString()).isEqualTo("active");
	}

	// ----- Helpers

	private MvcTestResult join(ReadyVenue venue, String email, String start) {
		UUID checkId = fixtures.verifiedEmail(venue.slug(), email);
		return api.post("/api/v1/waitlist-entries", Map.of("spaceId", venue.spaceId(), "date", WEDNESDAY, "start", start,
				"durationMin", 60, "contactCheckId", checkId, "name", "Guest " + email), null);
	}

	private MvcTestResult accept(String offerToken, String key) {
		return api.post("/api/v1/waitlist-offers/" + offerToken + "/accept", Map.of("acceptTerms", true), null,
				Map.of("Idempotency-Key", key));
	}

	private MvcTestResult bookSeries(ReadyVenue venue, UUID checkId, List<String> dates, String key) {
		return api.post("/api/v1/series", Map.of("spaceId", venue.spaceId(), "date", WEDNESDAY, "untilDate",
				"2027-03-24", "start", "19:00", "durationMin", 60, "dates", dates, "contactCheckId", checkId, "name",
				"Wednesday team", "acceptTerms", true), null, Map.of("Idempotency-Key", key));
	}

	private static Map<String, Object> pattern(ReadyVenue venue, String untilDate) {
		return Map.of("spaceId", venue.spaceId(), "date", WEDNESDAY, "untilDate", untilDate, "start", "19:00",
				"durationMin", 60);
	}

	/** The token in the latest offer link sent to this guest. Messages are log-only, so read the outbox event. */
	private String offerToken(String email) {
		String link = jdbc.sql("""
				select payload ->> 'link' from platform.outbox_events
				where topic = 'waitlist.offered' and payload ->> 'email' = :email
				order by created_at desc limit 1
				""").param("email", email).query(String.class).single();
		return link.substring(link.lastIndexOf('/') + 1);
	}

	private long offers(String email) {
		return jdbc.sql("""
				select count(*) from platform.outbox_events
				where topic = 'waitlist.offered' and payload ->> 'email' = :email
				""").param("email", email).query(Long.class).single();
	}

	private List<String> starts(Cookie owner, ReadyVenue venue, String seriesId) {
		List<String> starts = new ArrayList<>();
		expect(api.get("/api/v1/businesses/" + venue.id() + "/series/" + seriesId, owner), 200).get("bookings")
			.forEach(b -> starts.add(b.get("start").asString()));
		return starts;
	}

	private List<String> startTimes(ReadyVenue venue, String date) {
		var day = api.body(api.get("/api/v1/spaces/" + venue.spaceId() + "/availability?date=" + date
				+ "&durationMin=60", null));
		List<String> starts = new ArrayList<>();
		day.get("slots").forEach(s -> starts.add(s.get("start").asString()));
		return starts;
	}

	private JsonNode expect(MvcTestResult result, int status) {
		assertThat(result).as(() -> String.valueOf(api.body(result))).hasStatus(status);
		return api.body(result);
	}

	private String code(MvcTestResult result, int status) {
		return expect(result, status).get("code").asString();
	}

}
