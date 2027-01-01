package com.venora.api.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import com.venora.api.booking.application.HoldExpiry;
import com.venora.api.platform.application.OutboxDispatcher;
import com.venora.api.support.Fixtures;
import com.venora.api.support.Fixtures.ReadyVenue;
import com.venora.api.support.IntegrationTest;

import tools.jackson.databind.JsonNode;

/** The guide's booking acceptance tests (p. 24-25), run against PostgreSQL. */
class BookingAcceptanceTests extends IntegrationTest {

	private static final String FRIDAY = "2027-03-05";

	@Autowired
	HoldExpiry expiry;

	@Autowired
	OutboxDispatcher dispatcher;

	@Test
	void simultaneousBookingGivesOneHoldAndTheOtherSeesAlternatives() throws Exception {
		ReadyVenue venue = fixtures.readyVenue("banilad");
		UUID checkA = fixtures.verifiedEmail("banilad", "ana@example.com");
		UUID checkB = fixtures.verifiedEmail("banilad", "ben@example.com");
		UUID quoteA = fixtures.id(fixtures.quote(venue.spaceId(), FRIDAY, "18:00", 60));
		UUID quoteB = fixtures.id(fixtures.quote(venue.spaceId(), FRIDAY, "18:00", 60));

		CountDownLatch start = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		List<Future<MvcTestResult>> results = new ArrayList<>();
		for (var pair : List.of(List.of(quoteA, checkA), List.of(quoteB, checkB))) {
			Callable<MvcTestResult> task = () -> {
				start.await();
				return fixtures.hold(pair.get(0), pair.get(1), "Guest", UUID.randomUUID().toString());
			};
			results.add(pool.submit(task));
		}
		start.countDown();
		List<Integer> statuses = new ArrayList<>();
		JsonNode conflict = null;
		for (Future<MvcTestResult> f : results) {
			MvcTestResult r = f.get();
			statuses.add(r.getResponse().getStatus());
			if (r.getResponse().getStatus() == 409) {
				conflict = api.body(r);
			}
		}
		pool.shutdown();

		assertThat(statuses).containsExactlyInAnyOrder(201, 409);
		assertThat(conflict.get("code").asString()).isEqualTo("slot_taken");
		assertThat(conflict.get("alternatives")).isNotEmpty();
		assertThat(jdbc.sql("select count(*) from booking.reservations where state = 'held'").query(Long.class).single())
			.isEqualTo(1);
	}

	@Test
	void postgresRejectsOverlappingAllocationsEvenWithoutTheApplication() {
		ReadyVenue venue = fixtures.readyVenue("guard");
		fixtures.guestHold(venue, FRIDAY, "18:00", 60, "ana@example.com");
		UUID resource = jdbc.sql("select resource_id from booking.allocations limit 1").query(UUID.class).single();
		UUID reservation = jdbc.sql("select id from booking.reservations limit 1").query(UUID.class).single();

		assertThatThrownBy(() -> jdbc.sql("""
				insert into booking.allocations (business_id, resource_id, reservation_id, starts_at, ends_at)
				values (?, ?, ?, '2027-03-05 18:30+08', '2027-03-05 19:30+08')
				""").params(venue.id(), resource, reservation).update()).hasMessageContaining("allocations_no_overlap");
	}

	@Test
	void backToBackIsAllowedUntilABufferIsSet() {
		ReadyVenue venue = fixtures.readyVenue("buffer");
		fixtures.guestHold(venue, FRIDAY, "18:00", 60, "ana@example.com");

		assertThat(startTimes(venue, FRIDAY, 60)).contains("19:00").doesNotContain("18:00", "17:30");

		var withBuffer = new java.util.HashMap<>(Fixtures.policy("2027-03-02"));
		withBuffer.put("bufferMin", 15);
		api.post("/api/v1/businesses/" + venue.id() + "/spaces/" + venue.spaceId() + "/policies", withBuffer,
				venue.owner().session());
		fixtures.guestHold(venue, FRIDAY, "14:00", 60, "ben@example.com");

		// The first booking kept its own terms (no buffer); the new one reserves 14:00-15:15.
		assertThat(startTimes(venue, FRIDAY, 60)).contains("19:00", "15:30").doesNotContain("15:00", "13:00");
	}

	@Test
	void anUnpaidHoldLapsesAndCannotReclaimTheSlot() {
		ReadyVenue venue = fixtures.readyVenue("unpaid");
		JsonNode first = fixtures.guestHold(venue, FRIDAY, "18:00", 60, "ana@example.com");
		assertThat(first.get("state").asString()).isEqualTo("held");
		assertThat(first.get("holdUntil").asString()).isEqualTo("2027-03-01T00:15:00Z");

		clock.advance(Duration.ofMinutes(15));
		JsonNode second = fixtures.guestHold(venue, FRIDAY, "18:00", 60, "ben@example.com");

		assertThat(second.get("state").asString()).isEqualTo("held");
		var old = api.body(api.get("/api/v1/checkout/" + first.get("linkToken").asString(), null));
		assertThat(old.get("state").asString()).isEqualTo("expired");
		assertThat(old.get("amountDueNow").asLong()).isZero();
	}

	@Test
	void theExpiryJobReleasesDueHolds() {
		ReadyVenue venue = fixtures.readyVenue("job");
		fixtures.guestHold(venue, FRIDAY, "18:00", 60, "ana@example.com");
		assertThat(startTimes(venue, FRIDAY, 60)).doesNotContain("18:00");

		clock.advance(Duration.ofMinutes(14));
		assertThat(expiry.expireDue()).isZero();
		clock.advance(Duration.ofMinutes(1));
		assertThat(expiry.expireDue()).isEqualTo(1);

		assertThat(startTimes(venue, FRIDAY, 60)).contains("18:00");
		assertThat(jdbc.sql("select count(*) from booking.allocations where released_at is null and reservation_id is not null")
			.query(Long.class)
			.single()).isZero();
	}

	@Test
	void thePriceBoundaryQuoteIsKeptAfterRateEdits() {
		ReadyVenue venue = fixtures.readyVenue("boundary");
		var quote = api.body(fixtures.quote(venue.spaceId(), FRIDAY, "16:00", 180));
		assertThat(quote.get("total").asLong()).isEqualTo(165000);
		assertThat(quote.get("deposit").asLong()).isEqualTo(82500);
		assertThat(quote.get("balance").asLong()).isEqualTo(82500);
		JsonNode hold = fixtures.guestHold(venue, FRIDAY, "16:00", 180, "ana@example.com");

		String base = "/api/v1/businesses/" + venue.id() + "/spaces/" + venue.spaceId();
		api.post(base + "/pricing-rules", Map.of("name", "Friday surge", "priority", 50, "weekday", 5, "starts", "06:00",
				"ends", "24:00", "hourlyRate", 99900, "validFrom", "2027-03-01"), venue.owner().session());
		var booking = api.body(api.get("/api/v1/booking-links/" + hold.get("linkToken").asString(), null));

		assertThat(booking.get("total").asLong()).isEqualTo(165000);
		assertThat(booking.get("deposit").asLong()).isEqualTo(82500);
		assertThat(booking.get("items")).hasSize(2);
		assertThat(api.body(fixtures.quote(venue.spaceId(), "2027-03-12", "16:00", 180)).get("total").asLong())
			.isEqualTo(3 * 99900);
	}

	@Test
	void theSameRequestKeyCreatesOneHold() {
		ReadyVenue venue = fixtures.readyVenue("repeat");
		UUID check = fixtures.verifiedEmail("repeat", "ana@example.com");
		UUID quote = fixtures.id(fixtures.quote(venue.spaceId(), FRIDAY, "18:00", 60));
		String key = UUID.randomUUID().toString();

		var first = fixtures.hold(quote, check, "Ana", key);
		var again = fixtures.hold(quote, check, "Ana", key);
		var changed = fixtures.hold(quote, check, "Ana Changed", key);

		assertThat(first).hasStatus(201);
		assertThat(again).hasStatus(201);
		assertThat(api.body(again).get("reference").asString()).isEqualTo(api.body(first).get("reference").asString());
		assertThat(changed).hasStatus(422);
		assertThat(jdbc.sql("select count(*) from booking.reservations").query(Long.class).single()).isEqualTo(1);
	}

	@Test
	void guestsMustVerifyTheirContactAndWrongCodesRunOut() {
		ReadyVenue venue = fixtures.readyVenue("verify");
		UUID quote = fixtures.id(fixtures.quote(venue.spaceId(), FRIDAY, "18:00", 60));
		var started = api.body(api.post("/api/v1/contact-checks",
				Map.of("slug", "verify", "channel", "phone", "destination", "0917 123 4567"), null));
		String checkId = started.get("id").asString();

		var unverified = fixtures.hold(quote, UUID.fromString(checkId), "Ana", UUID.randomUUID().toString());
		List<Integer> tries = new ArrayList<>();
		for (int i = 0; i < 5; i++) {
			tries.add(api.post("/api/v1/contact-checks/" + checkId + "/verify", Map.of("code", "000000x"), null)
				.getResponse()
				.getStatus());
		}
		var late = api.post("/api/v1/contact-checks/" + checkId + "/verify",
				Map.of("code", codes.lastCode("+639171234567")), null);

		assertThat(started.get("destination").asString()).isEqualTo("+63917***4567");
		assertThat(unverified).hasStatus(409);
		assertThat(tries).containsExactly(400, 400, 400, 400, 409);
		assertThat(late).hasStatus(409);
		assertThat(api.body(late).get("code").asString()).isEqualTo("check_failed");
	}

	@Test
	void aNoDepositBookingIsConfirmedAtOnce() {
		ReadyVenue venue = fixtures.readyVenue("free");
		var noDeposit = new java.util.HashMap<>(Fixtures.policy("2027-03-01"));
		noDeposit.put("depositBps", 0);
		api.post("/api/v1/businesses/" + venue.id() + "/spaces/" + venue.spaceId() + "/policies", noDeposit,
				venue.owner().session());

		JsonNode hold = fixtures.guestHold(venue, FRIDAY, "10:00", 60, "ana@example.com");

		assertThat(hold.get("state").asString()).isEqualTo("confirmed");
		assertThat(hold.get("nextAction").asString()).isEqualTo("none");
		assertThat(hold.get("holdUntil").isNull()).isTrue();
	}

	@Test
	void aReceptionistBooksAWalkInOnlyAtTheirBranch() {
		ReadyVenue venue = fixtures.readyVenue("desk");
		UUID talisay = fixtures.branch(venue.venue(), "Talisay");
		var desk = fixtures.staff(venue.venue(), "desk@desk.test", "receptionist", List.of(venue.branchId()));
		var other = fixtures.staff(venue.venue(), "other@desk.test", "receptionist", List.of(talisay));
		UUID quote = fixtures.id(fixtures.quote(venue.spaceId(), "2027-03-01", "09:00", 60));
		Map<String, Object> walkIn = Map.of("quoteId", quote, "source", "walk_in", "name", "Carlo",
				"phone", "0918 000 1111", "staffNote", "Paying cash at the desk");

		var wrongBranch = api.post("/api/v1/businesses/" + venue.id() + "/bookings", walkIn, other.session(),
				Map.of("Idempotency-Key", UUID.randomUUID().toString()));
		var booked = api.post("/api/v1/businesses/" + venue.id() + "/bookings", walkIn, desk.session(),
				Map.of("Idempotency-Key", UUID.randomUUID().toString()));

		assertThat(wrongBranch).hasStatus(403);
		assertThat(booked).hasStatus(201);
		var list = api.body(api.get("/api/v1/businesses/" + venue.id() + "/reservations?from=2027-03-01T00:00:00Z&to=2027-03-02T00:00:00Z",
				desk.session()));
		assertThat(list).hasSize(1);
		assertThat(list.get(0).get("source").asString()).isEqualTo("walk_in");
		assertThat(list.get(0).get("customer").get("phone").asString()).isEqualTo("+639180001111");
		assertThat(list.get(0).get("staffNote").asString()).isEqualTo("Paying cash at the desk");
	}

	@Test
	void branchAccessAndPublicResponsesHideCustomers() throws Exception {
		ReadyVenue venue = fixtures.readyVenue("scoped");
		UUID talisay = fixtures.branch(venue.venue(), "Talisay");
		var talisayDesk = fixtures.staff(venue.venue(), "t@scoped.test", "receptionist", List.of(talisay));
		JsonNode hold = fixtures.guestHold(venue, FRIDAY, "18:00", 60, "ana@example.com");
		String base = "/api/v1/businesses/" + venue.id();

		var list = api.get(base + "/reservations?branchId=" + venue.branchId()
				+ "&from=2027-03-05T00:00:00Z&to=2027-03-06T00:00:00Z", talisayDesk.session());
		var all = api.body(api.get(base + "/reservations?from=2027-03-05T00:00:00Z&to=2027-03-06T00:00:00Z",
				talisayDesk.session()));
		var detail = api.get(base + "/reservations/" + hold.get("reservationId").asString(), talisayDesk.session());
		String availability = api.get("/api/v1/spaces/" + venue.spaceId() + "/availability?date=" + FRIDAY
				+ "&durationMin=60", null).getResponse().getContentAsString();
		String checkout = api.get("/api/v1/checkout/" + hold.get("linkToken").asString(), null)
			.getResponse()
			.getContentAsString();

		assertThat(list).hasStatus(403);
		assertThat(all).isEmpty();
		assertThat(detail).hasStatus(403);
		assertThat(availability).doesNotContain("ana@example.com", "Guest ana", hold.get("reference").asString());
		assertThat(checkout).doesNotContain("staffNote", "\"email\"", "\"phone\"", "customerId");
		assertThat(api.get("/api/v1/checkout/not-a-real-token", null)).hasStatus(404);
	}

	@Test
	void aSharedFloorBlocksTheFullCourtButNotTheOtherThirds() {
		ReadyVenue venue = fixtures.readyVenue("floor");
		String base = "/api/v1/businesses/" + venue.id();
		var owner = venue.owner().session();
		List<String> thirds = new ArrayList<>();
		for (String name : List.of("P1", "P2", "P3")) {
			thirds.add(api.body(api.post(base + "/branches/" + venue.branchId() + "/resources",
					Map.of("name", name, "kind", "section"), owner)).get("id").asString());
		}
		UUID full = space(venue, "Full court", thirds);
		UUID p1 = space(venue, "Court P1", List.of(thirds.get(0)));
		UUID p2 = space(venue, "Court P2", List.of(thirds.get(1)));
		UUID p3 = space(venue, "Court P3", List.of(thirds.get(2)));

		UUID check = fixtures.verifiedEmail("floor", "ana@example.com");
		var held = api.body(fixtures.hold(fixtures.id(fixtures.quote(p2, FRIDAY, "18:00", 60)), check, "Ana",
				UUID.randomUUID().toString()));

		assertThat(fixtures.quote(full, FRIDAY, "18:00", 60)).hasStatus(409);
		assertThat(fixtures.quote(p1, FRIDAY, "18:00", 60)).hasStatus(201);
		assertThat(fixtures.quote(p3, FRIDAY, "18:00", 60)).hasStatus(201);

		clock.advance(Duration.ofMinutes(16));
		expiry.expireDue();
		assertThat(fixtures.quote(full, FRIDAY, "18:00", 60)).hasStatus(201);
		assertThat(held.get("state").asString()).isEqualTo("held");
	}

	@Test
	void aClosureNeverDisplacesABooking() {
		ReadyVenue venue = fixtures.readyVenue("closure");
		JsonNode hold = fixtures.guestHold(venue, FRIDAY, "18:00", 60, "ana@example.com");
		String blocks = "/api/v1/businesses/" + venue.id() + "/blocks";
		var owner = venue.owner().session();

		var clash = api.post(blocks, Map.of("branchId", venue.branchId(), "spaceIds", List.of(venue.spaceId()),
				"startsAt", FRIDAY + "T17:00:00", "endsAt", FRIDAY + "T20:00:00", "reason", "Resurfacing"), owner);
		var morning = api.post(blocks, Map.of("branchId", venue.branchId(), "spaceIds", List.of(venue.spaceId()),
				"startsAt", FRIDAY + "T08:00:00", "endsAt", FRIDAY + "T12:00:00", "reason", "Resurfacing"), owner);

		assertThat(clash).hasStatus(409);
		assertThat(api.body(clash).get("references").get(0).asString()).isEqualTo(hold.get("reference").asString());
		assertThat(morning).hasStatus(201);
		assertThat(startTimes(venue, FRIDAY, 60)).doesNotContain("08:00", "11:00").contains("12:00");

		api.post(blocks + "/" + api.body(morning).get("id").asString() + "/cancel", Map.of("reason", "Done early"),
				owner);
		assertThat(startTimes(venue, FRIDAY, 60)).contains("08:00");
	}

	@Test
	void holdsAreAnnouncedThroughTheOutbox() {
		ReadyVenue venue = fixtures.readyVenue("outbox");
		fixtures.guestHold(venue, FRIDAY, "18:00", 60, "ana@example.com");

		var topics = jdbc.sql("select topic from platform.outbox_events where state = 'pending' order by created_at")
			.query(String.class)
			.list();
		int delivered = dispatcher.dispatchPending();

		assertThat(topics).containsExactly("booking.held");
		assertThat(delivered).isEqualTo(1);
		assertThat(jdbc.sql("select state from platform.outbox_events").query(String.class).single())
			.isEqualTo("published");
	}

	@Test
	void theSetupTestIsRequiredAndLeavesNoBookingBehind() {
		var venue = fixtures.venue("fresh");
		var owner = venue.owner().session();
		String base = "/api/v1/businesses/" + venue.id();
		UUID branch = fixtures.branch(venue, "Main");
		var hours = new ArrayList<Map<String, Object>>();
		for (int d = 1; d <= 7; d++) {
			hours.add(Map.of("weekday", d, "opens", "08:00", "closes", "22:00"));
		}
		api.put(base + "/branches/" + branch + "/hours", Map.of("effectiveFrom", "2027-01-01", "periods", hours), owner);
		UUID space = fixtures.id(api.post(base + "/spaces",
				Map.of("branchId", branch, "name", "Court 1", "capacity", 10, "baseHourly", 30000), owner));
		api.post(base + "/spaces/" + space + "/policies", Fixtures.policy("2027-01-01"), owner);

		var before = api.body(api.get(base + "/setup", owner));
		var test = api.body(api.post(base + "/setup/test-booking", Map.of("spaceId", space), owner));
		var after = api.body(api.get(base + "/setup", owner));

		assertThat(item(before, "testBooking").get("done").asBoolean()).isFalse();
		assertThat(test.get("passed").asBoolean()).isTrue();
		assertThat(test.get("walkIn").asString()).isEqualTo("refused");
		assertThat(item(after, "testBooking").get("done").asBoolean()).isTrue();
		assertThat(jdbc.sql("select count(*) from booking.reservations").query(Long.class).single()).isZero();
		assertThat(jdbc.sql("select count(*) from customer.customers").query(Long.class).single()).isZero();
	}

	private UUID space(ReadyVenue venue, String name, List<String> sections) {
		String base = "/api/v1/businesses/" + venue.id();
		var owner = venue.owner().session();
		UUID id = fixtures.id(api.post(base + "/spaces", Map.of("branchId", venue.branchId(), "name", name, "capacity", 10,
				"baseHourly", 45000, "resourceIds", sections), owner));
		api.post(base + "/spaces/" + id + "/policies", Fixtures.policy("2027-01-01"), owner);
		api.post(base + "/spaces/" + id + "/publish", Map.of("published", true), owner);
		return id;
	}

	private List<String> startTimes(ReadyVenue venue, String date, int durationMin) {
		var day = api.body(api.get("/api/v1/spaces/" + venue.spaceId() + "/availability?date=" + date + "&durationMin="
				+ durationMin, null));
		List<String> starts = new ArrayList<>();
		day.get("slots").forEach(s -> starts.add(s.get("start").asString()));
		return starts;
	}

	private static JsonNode item(JsonNode checklist, String key) {
		for (JsonNode item : checklist.get("items")) {
			if (item.get("key").asString().equals(key)) {
				return item;
			}
		}
		throw new AssertionError("No checklist item " + key);
	}

}
