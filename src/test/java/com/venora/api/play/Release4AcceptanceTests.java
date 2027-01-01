package com.venora.api.play;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import com.venora.api.play.application.RosterService;
import com.venora.api.platform.application.OutboxDispatcher;
import com.venora.api.support.Fixtures.Person;
import com.venora.api.support.Fixtures.ReadyVenue;
import com.venora.api.support.IntegrationTest;

import jakarta.servlet.http.Cookie;
import tools.jackson.databind.JsonNode;

/**
 * Release 4, Venora Play: an organizer fills a game on their one booking without another reservation, the player
 * queue and offers, shares paid to the venue (which lower the balance) kept apart from shares paid to the organizer
 * (which never do), the venue changing or canceling the booking, and contributions returned by whoever received
 * them.
 */
class Release4AcceptanceTests extends IntegrationTest {

	private static final String FRIDAY = "2027-03-05";

	private static final byte[] PNG = { (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13 };

	@Autowired
	RosterService roster;

	@Autowired
	OutboxDispatcher dispatcher;

	@Test
	void anOrganizerFillsAGameWithoutAnotherReservation() {
		ReadyVenue venue = fixtures.readyVenue("play");
		Cookie owner = venue.owner().session();
		Person org = player("org@example.com", "Org");
		JsonNode hold = fixtures.guestHold(venue, FRIDAY, "18:00", 120, "org@example.com");
		UUID reservationId = UUID.fromString(hold.get("reservationId").asString());

		assertThat(api.post("/api/v1/play/games", game(hold, 4, "open", 20000, "venue"),
				fixtures.person("noprofile@example.com", "No profile").session()))
			.hasStatus(409);
		JsonNode draft = expect(api.post("/api/v1/play/games", game(hold, 4, "open", 20000, "venue"), org.session()),
				201);
		UUID gameId = id(draft);
		assertThat(draft.get("state").asString()).isEqualTo("draft");
		assertThat(expect(api.get("/api/v1/play/games", null), 200)).isEmpty();
		assertThat(api.get("/api/v1/play/games/" + gameId, null)).hasStatus(404);
		assertThat(code(api.post("/api/v1/play/games", game(hold, 4, "open", 20000, "venue"), org.session())))
			.isEqualTo("game_exists");
		assertThat(code(api.post(games(gameId) + "/publish", null, org.session())))
			.isEqualTo("booking_not_confirmed");

		expect(api.post("/api/v1/bookings/" + reservationId + "/payments",
				Map.of("method", "gcash", "amount", 60000, "reference", "GC-ORG-1"), owner, key()), 201);
		assertThat(expect(api.post(games(gameId) + "/publish", null, org.session()), 200).get("state").asString())
			.isEqualTo("open");

		JsonNode listed = expect(api.get("/api/v1/play/games?sport=Basketball&date=" + FRIDAY, null), 200);
		assertThat(listed).hasSize(1);
		assertThat(listed.get(0).get("placesLeft").asLong()).isEqualTo(4);
		assertThat(listed.get(0).get("venue").get("spaceName").asString()).isEqualTo("Court A");
		assertThat(listed.toString()).doesNotContain("org@example.com").doesNotContain("Guest ")
			.doesNotContain(hold.get("linkToken").asString());
		assertThat(expect(api.get("/api/v1/play/games?date=2027-03-06", null), 200)).isEmpty();

		List<Person> players = new ArrayList<>();
		for (int i = 1; i <= 5; i++) {
			players.add(player("p" + i + "@example.com", "Player " + i));
		}
		for (Person p : players) {
			expect(api.post(games(gameId) + "/join", null, p.session()), 200);
		}
		assertThat(code(api.post(games(gameId) + "/join", null, players.get(0).session())))
			.isEqualTo("already_joined");
		assertThat(code(api.post(games(gameId) + "/join", null, org.session()))).isEqualTo("organizer");

		JsonNode publicView = expect(api.get(games(gameId), null), 200);
		assertThat(publicView.get("placesLeft").asLong()).isZero();
		assertThat(publicView.get("waiting").asLong()).isEqualTo(1);
		assertThat(publicView.get("me").isNull()).isTrue();
		assertThat(publicView.get("organizer").isNull()).isTrue();
		assertThat(publicView.toString()).doesNotContain("Meet at the gate").doesNotContain("Player 1");

		// Three venue shares cover the ₱600 still due; the fourth player owes the organizer.
		JsonNode p1 = expect(api.get(games(gameId), players.get(0).session()), 200).get("me");
		assertThat(p1.get("state").asString()).isEqualTo("joined");
		assertThat(p1.get("attendance").asString()).isEqualTo("Meet at the gate");
		assertThat(p1.get("players")).hasSize(4);
		assertThat(p1.get("shares").get(0).get("recipient").asString()).isEqualTo("venue");
		assertThat(p1.get("shares").get(0).get("paymentInstructions").get("gcash").asString()).contains("0917");
		JsonNode p4 = expect(api.get(games(gameId), players.get(3).session()), 200).get("me");
		assertThat(p4.get("shares")).hasSize(1);
		assertThat(p4.get("shares").get(0).get("recipient").asString()).isEqualTo("organizer");
		JsonNode p5 = expect(api.get(games(gameId), players.get(4).session()), 200).get("me");
		assertThat(p5.get("state").asString()).isEqualTo("waiting");
		assertThat(p5.get("attendance").isNull()).isTrue();
		assertThat(p5.get("players")).isEmpty();

		// A player leaves: their unpaid share closes and the first in the queue is offered the place.
		expect(api.post(games(gameId) + "/leave", Map.of("reason", "Twisted ankle"), players.get(1).session()), 200);
		JsonNode offered = expect(api.get(games(gameId), players.get(4).session()), 200).get("me");
		assertThat(offered.get("state").asString()).isEqualTo("offered");
		assertThat(topics("play.offered")).containsExactly("p5@example.com");
		expect(api.post("/api/v1/play/offers/" + offered.get("offer").get("id").asString() + "/accept", null,
				players.get(4).session()), 200);
		JsonNode p5Joined = expect(api.get(games(gameId), players.get(4).session()), 200).get("me");
		assertThat(p5Joined.get("state").asString()).isEqualTo("joined");
		assertThat(p5Joined.get("shares").get(0).get("recipient").asString()).isEqualTo("venue");

		// A venue share's proof, once verified, is one payment and lowers the balance.
		UUID p1Share = UUID.fromString(p1.get("shares").get(0).get("id").asString());
		expect(proof(gameId, p1Share, "GC-P1", players.get(0).session()), 201);
		assertThat(proof(gameId, p1Share, "GC-P1-AGAIN", players.get(0).session())).hasStatus(409);
		expect(api.post("/api/v1/payment-attempts/" + attemptFor("GC-P1") + "/review", Map.of("decision", "approve"),
				owner), 200);

		// An organizer share is reported by the player and confirmed by the organizer; the venue is not involved.
		UUID p4Share = UUID.fromString(p4.get("shares").get(0).get("id").asString());
		assertThat(code(proof(gameId, p4Share, "GC-P4", players.get(3).session()))).isEqualTo("organizer_share");
		expect(api.post(games(gameId) + "/shares/" + p4Share + "/sent", Map.of("reference", "Cash to Org"),
				players.get(3).session()), 200);
		JsonNode organizer = expect(api.post(games(gameId) + "/shares/" + p4Share + "/received", null, org.session()),
				200).get("organizer");
		assertThat(organizer.get("paidToVenue").asLong()).isEqualTo(80000);
		assertThat(organizer.get("balance").asLong()).isEqualTo(40000);
		assertThat(organizer.get("receivedByOrganizer").asLong()).isEqualTo(20000);
		assertThat(organizer.get("owedToOrganizer").asLong()).isZero();
		assertThat(organizer.get("roster")).hasSize(5);
		assertThat(jdbc.sql("select count(*) from payment.payments where reservation_id = :id")
			.param("id", reservationId).query(Long.class).single()).isEqualTo(2);

		// One booking, one reservation: the game never made another.
		assertThat(jdbc.sql("select count(*) from booking.reservations where business_id = :b")
			.param("b", venue.id()).query(Long.class).single()).isEqualTo(1);
		assertThat(jdbc.sql("select count(*) from booking.allocations where released_at is null")
			.query(Long.class).single()).isEqualTo(1);
		assertThat(jdbc.sql("select count(*) from access.business_members where business_id = :b")
			.param("b", venue.id()).query(Long.class).single()).isEqualTo(1);

		UUID p1Participant = UUID.fromString(p1.get("participantId").asString());
		expect(api.post(games(gameId) + "/participants/" + p1Participant + "/attendance", Map.of("attended", true),
				org.session()), 200);
		assertThat(api.post(games(gameId) + "/participants/" + p1Participant + "/attendance",
				Map.of("attended", true), players.get(0).session())).hasStatus(403);
		assertThat(api.patch(games(gameId), Map.ofEntries(Map.entry("sport", "Basketball"), Map.entry("level", "all"),
				Map.entry("limit", 3), Map.entry("joining", "open"), Map.entry("share", 20000)), org.session()))
			.hasStatus(400);

		// The venue moves the booking: sign-ups pause until the organizer confirms the new time.
		expect(api.post("/api/v1/bookings/" + reservationId + "/move", Map.of("date", FRIDAY, "start", "20:00"), owner),
				200);
		dispatchAll();
		JsonNode paused = expect(api.get(games(gameId), null), 200);
		assertThat(paused.get("state").asString()).isEqualTo("paused");
		assertThat(paused.get("start").asString()).startsWith("20:00");
		assertThat(jdbc.sql("""
				select g.starts_at = r.starts_at from play.games g join booking.reservations r on r.id = g.reservation_id
				where g.id = :id""").param("id", gameId).query(Boolean.class).single()).isTrue();
		assertThat(topics("play.paused")).hasSize(4);
		assertThat(code(api.post(games(gameId) + "/join", null, players.get(1).session()))).isEqualTo("game_not_open");
		assertThat(expect(api.post(games(gameId) + "/publish", null, org.session()), 200).get("state").asString())
			.isEqualTo("open");
		assertThat(expect(api.get("/api/v1/play/games?sport=basketball", null), 200)).hasSize(1);

		// Once the booking's new time starts, the game is no longer listed.
		clock.setManila("2027-03-05T20:00");
		assertThat(expect(api.get("/api/v1/play/games", null), 200)).isEmpty();
	}

	@Test
	void anOfferRunsOutAndThePlacePassesToTheNextPlayer() {
		ReadyVenue venue = fixtures.readyVenue("queue");
		Person org = player("org2@example.com", "Org");
		JsonNode hold = fixtures.guestHold(venue, FRIDAY, "18:00", 60, "org2@example.com");
		confirm(venue, hold);
		UUID gameId = id(expect(api.post("/api/v1/play/games", game(hold, 1, "open", 0, "organizer"), org.session()),
				201));
		Person ana = player("ana@example.com", "Ana");
		Person ben = player("ben@example.com", "Ben");
		Person cy = player("cy@example.com", "Cy");
		for (Person p : List.of(ana, ben, cy)) {
			expect(api.post(games(gameId) + "/join", null, p.session()), 200);
		}
		assertThat(state(gameId, ben)).isEqualTo("waiting");
		expect(api.post(games(gameId) + "/leave", null, ana.session()), 200);
		assertThat(state(gameId, ben)).isEqualTo("offered");
		assertThat(state(gameId, cy)).isEqualTo("waiting");

		clock.advance(Duration.ofMinutes(31));
		assertThat(roster.expireOffers()).isEqualTo(1);
		assertThat(state(gameId, ben)).isEqualTo("lapsed");
		JsonNode cyView = expect(api.get(games(gameId), cy.session()), 200).get("me");
		assertThat(cyView.get("state").asString()).isEqualTo("offered");
		String offerId = cyView.get("offer").get("id").asString();
		assertThat(api.post("/api/v1/play/offers/" + offerId + "/accept", null, ben.session())).hasStatus(404);
		expect(api.post("/api/v1/play/offers/" + offerId + "/decline", null, cy.session()), 200);
		assertThat(state(gameId, cy)).isEqualTo("left");
		assertThat(expect(api.get(games(gameId), null), 200).get("placesLeft").asLong()).isEqualTo(1);
		assertThat(code(api.post("/api/v1/play/offers/" + offerId + "/accept", null, cy.session())))
			.isEqualTo("offer_closed");

		// Someone who lapsed can ask again; with a place free and nobody waiting, they get it.
		expect(api.post(games(gameId) + "/join", null, ben.session()), 200);
		assertThat(state(gameId, ben)).isEqualTo("joined");

		// With approval, the organizer decides; a full game queues the accepted player.
		expect(api.patch(games(gameId), Map.ofEntries(Map.entry("sport", "Basketball"), Map.entry("level", "all"),
				Map.entry("limit", 1), Map.entry("joining", "approval"), Map.entry("share", 0)), org.session()), 200);
		Person dee = player("dee@example.com", "Dee");
		expect(api.post(games(gameId) + "/join", null, dee.session()), 200);
		assertThat(state(gameId, dee)).isEqualTo("requested");
		UUID deeId = participant(gameId, dee);
		expect(api.post(games(gameId) + "/participants/" + deeId + "/approve", null, org.session()), 200);
		assertThat(state(gameId, dee)).isEqualTo("waiting");
		expect(api.patch(games(gameId), Map.ofEntries(Map.entry("sport", "Basketball"), Map.entry("level", "all"),
				Map.entry("limit", 2), Map.entry("joining", "approval"), Map.entry("share", 0)), org.session()), 200);
		assertThat(state(gameId, dee)).isEqualTo("offered");
		expect(api.post(games(gameId) + "/participants/" + deeId + "/remove", Map.of("reason", "Rude in chat"),
				org.session()), 200);
		assertThat(code(api.post(games(gameId) + "/join", null, dee.session()))).isEqualTo("not_accepted");
	}

	@Test
	void aCanceledBookingCancelsTheGameAndEachPayerIsReturnedByWhoeverReceivedIt() {
		ReadyVenue venue = fixtures.readyVenue("cancel");
		Cookie owner = venue.owner().session();
		Person org = player("org3@example.com", "Org");
		JsonNode hold = fixtures.guestHold(venue, FRIDAY, "18:00", 60, "org3@example.com");
		UUID reservationId = confirm(venue, hold);
		UUID gameId = id(expect(api.post("/api/v1/play/games", game(hold, 2, "open", 30000, "venue"), org.session()),
				201));
		Person ana = player("ana3@example.com", "Ana");
		Person ben = player("ben3@example.com", "Ben");
		expect(api.post(games(gameId) + "/join", null, ana.session()), 200);
		expect(api.post(games(gameId) + "/join", null, ben.session()), 200);
		UUID anaShare = share(gameId, ana, "venue");
		UUID benShare = share(gameId, ben, "organizer");
		expect(proof(gameId, anaShare, "GC-ANA", ana.session()), 201);
		expect(api.post("/api/v1/payment-attempts/" + attemptFor("GC-ANA") + "/review", Map.of("decision", "approve"),
				owner), 200);
		expect(api.post(games(gameId) + "/shares/" + benShare + "/received", Map.of("reference", "cash"),
				org.session()), 200);

		expect(api.post("/api/v1/bookings/" + reservationId + "/cancel", Map.of("reason", "Court repairs"), owner),
				200);
		dispatchAll();
		JsonNode anaView = expect(api.get(games(gameId), ana.session()), 200);
		assertThat(anaView.get("state").asString()).isEqualTo("canceled");
		assertThat(topics("play.canceled")).containsExactlyInAnyOrder("ana3@example.com", "ben3@example.com");
		JsonNode anaReturn = anaView.get("me").get("shares").get(0).get("contributions").get(0).get("returned");
		assertThat(anaReturn.get("status").asString()).isEqualTo("refunding");
		JsonNode benReturn = expect(api.get(games(gameId), ben.session()), 200).get("me").get("shares").get(0)
			.get("contributions").get(0).get("returned");
		assertThat(benReturn.get("status").asString()).isEqualTo("requested");

		// The venue refunds Ana's payment as usual; her return follows it.
		UUID anaRefund = jdbc.sql("""
				select r.refund_id from play.contribution_returns r
				join play.contributions c on c.id = r.contribution_id where c.payer_name = 'Ana'
				""").query(UUID.class).single();
		expect(api.post("/api/v1/refunds/" + anaRefund + "/approve", Map.of("note", "Court repairs"), owner), 200);
		expect(api.post("/api/v1/refunds/" + anaRefund + "/complete", Map.of("reference", "GC-REF-ANA"), owner,
				key()), 200);
		JsonNode anaDone = expect(api.get(games(gameId), ana.session()), 200).get("me").get("shares").get(0)
			.get("contributions").get(0).get("returned");
		assertThat(anaDone.get("status").asString()).isEqualTo("completed");

		// The organizer returns what Ben paid them; staff never see it.
		assertThat(expect(api.get("/api/v1/businesses/" + venue.id() + "/play/returns?status=requested", owner), 200))
			.isEmpty();
		assertThat(api.post("/api/v1/play/returns/" + benReturn.get("id").asString() + "/complete",
				Map.of("reference", "GC-ORG-BACK"), ben.session())).hasStatus(403);
		JsonNode benDone = expect(api.post("/api/v1/play/returns/" + benReturn.get("id").asString() + "/complete",
				Map.of("reference", "GC-ORG-BACK"), org.session()), 200);
		assertThat(benDone.get("organizer").get("roster").toString()).contains("\"status\":\"completed\"");
	}

	@Test
	void aPlayerWhoLeavesAsksForTheirVenuePaymentAndStaffRefundIt() {
		ReadyVenue venue = fixtures.readyVenue("return");
		Cookie owner = venue.owner().session();
		Person org = player("org4@example.com", "Org");
		JsonNode hold = fixtures.guestHold(venue, FRIDAY, "18:00", 60, "org4@example.com");
		confirm(venue, hold);
		UUID gameId = id(expect(api.post("/api/v1/play/games", game(hold, 2, "approval", 15000, "venue"),
				org.session()), 201));
		Person ana = player("ana4@example.com", "Ana");
		expect(api.post(games(gameId) + "/join", null, ana.session()), 200);
		expect(api.post(games(gameId) + "/participants/" + participant(gameId, ana) + "/approve", null, org.session()),
				200);
		assertThat(topics("play.joined")).containsExactly("ana4@example.com");
		UUID anaShare = share(gameId, ana, "venue");
		expect(proof(gameId, anaShare, "GC-ANA4", ana.session()), 201);
		expect(api.post("/api/v1/payment-attempts/" + attemptFor("GC-ANA4") + "/review", Map.of("decision", "approve"),
				owner), 200);
		UUID contribution = UUID.fromString(expect(api.get(games(gameId), ana.session()), 200).get("me").get("shares")
			.get(0).get("contributions").get(0).get("id").asString());

		assertThat(code(api.post(games(gameId) + "/returns", Map.of("contributionId", contribution, "reason", "Sick"),
				ana.session()))).isEqualTo("still_playing");
		expect(api.post(games(gameId) + "/leave", null, ana.session()), 200);
		expect(api.post(games(gameId) + "/returns", Map.of("contributionId", contribution, "reason", "Sick"),
				ana.session()), 201);
		assertThat(code(api.post(games(gameId) + "/returns", Map.of("contributionId", contribution, "reason", "Sick"),
				ana.session()))).isEqualTo("return_exists");

		JsonNode queue = expect(api.get("/api/v1/businesses/" + venue.id() + "/play/returns", owner), 200);
		assertThat(queue).hasSize(1);
		assertThat(queue.get(0).get("payerName").asString()).isEqualTo("Ana");
		String returnId = queue.get(0).get("id").asString();
		assertThat(code(api.post("/api/v1/play/returns/" + returnId + "/complete", null, org.session())))
			.isEqualTo("venue_contribution");
		Map<String, String> refundKey = key();
		JsonNode refunding = expect(api.post("/api/v1/businesses/" + venue.id() + "/play/returns/" + returnId
				+ "/refund", Map.of(), owner, refundKey), 200);
		assertThat(refunding.get("status").asString()).isEqualTo("refunding");
		expect(api.post("/api/v1/businesses/" + venue.id() + "/play/returns/" + returnId + "/refund", Map.of(), owner,
				refundKey), 200);
		String refundId = refunding.get("refundId").asString();
		assertThat(jdbc.sql("select count(*) from payment.refunds").query(Long.class).single()).isEqualTo(1);
		expect(api.post("/api/v1/refunds/" + refundId + "/approve", Map.of("note", "Left early"), owner), 200);
		expect(api.post("/api/v1/refunds/" + refundId + "/complete", Map.of("reference", "GC-BACK-4"), owner, key()),
				200);
		JsonNode done = expect(api.get("/api/v1/businesses/" + venue.id() + "/play/returns?status=completed", owner),
				200);
		assertThat(done).hasSize(1);
		JsonNode money = expect(api.get("/api/v1/bookings/" + hold.get("reservationId").asString() + "/money", owner),
				200);
		assertThat(money.get("balance").asLong()).isEqualTo(30000);
	}

	// ----- Helpers

	private Person player(String email, String name) {
		Person p = fixtures.person(email, name);
		expect(api.put("/api/v1/play/profile", Map.of("displayName", name, "skill", "intermediate", "sports",
				List.of("Basketball"), "homeCity", "Cebu"), p.session()), 200);
		return p;
	}

	private UUID confirm(ReadyVenue venue, JsonNode hold) {
		UUID reservationId = UUID.fromString(hold.get("reservationId").asString());
		expect(api.post("/api/v1/bookings/" + reservationId + "/payments",
				Map.of("method", "gcash", "amount", hold.get("deposit").asLong(), "reference",
						"GC-DEP-" + reservationId.toString().substring(0, 8)),
				venue.owner().session(), key()), 201);
		return reservationId;
	}

	private static Map<String, Object> game(JsonNode hold, int limit, String joining, long share, String recipient) {
		Map<String, Object> body = new HashMap<>();
		body.put("bookingToken", hold.get("linkToken").asString());
		body.put("sport", "Basketball");
		body.put("level", "all");
		body.put("limit", limit);
		body.put("joining", joining);
		body.put("terms", "Full-court runs, bring a dark and a light shirt.");
		body.put("attendance", "Meet at the gate");
		body.put("share", share);
		body.put("recipient", recipient);
		return body;
	}

	private String state(UUID gameId, Person p) {
		return expect(api.get(games(gameId), p.session()), 200).get("me").get("state").asString();
	}

	private UUID participant(UUID gameId, Person p) {
		return UUID.fromString(
				expect(api.get(games(gameId), p.session()), 200).get("me").get("participantId").asString());
	}

	private UUID share(UUID gameId, Person p, String recipient) {
		JsonNode shares = expect(api.get(games(gameId), p.session()), 200).get("me").get("shares");
		assertThat(shares).hasSize(1);
		assertThat(shares.get(0).get("recipient").asString()).isEqualTo(recipient);
		return UUID.fromString(shares.get(0).get("id").asString());
	}

	private MvcTestResult proof(UUID gameId, UUID shareId, String reference, Cookie session) {
		return mvc.post()
			.uri(games(gameId) + "/shares/" + shareId + "/proof")
			.multipart()
			.file(new MockMultipartFile("file", "proof.png", "image/png", PNG))
			.param("method", "gcash")
			.param("reference", reference)
			.header("Idempotency-Key", UUID.randomUUID().toString())
			.cookie(session)
			.with(csrf())
			.exchange();
	}

	private UUID attemptFor(String reference) {
		return jdbc.sql("select id from payment.payment_attempts where reference = :ref")
			.param("ref", reference)
			.query(UUID.class)
			.single();
	}

	/** The addresses each message of this topic went to. */
	private List<String> topics(String topic) {
		return jdbc.sql("select payload ->> 'email' from platform.outbox_events where topic = :t order by created_at")
			.param("t", topic)
			.query(String.class)
			.list();
	}

	private void dispatchAll() {
		while (dispatcher.dispatchPending() > 0) {
			// keep going until every pending event is handled
		}
	}

	private static String games(UUID gameId) {
		return "/api/v1/play/games/" + gameId;
	}

	private static Map<String, String> key() {
		return Map.of("Idempotency-Key", UUID.randomUUID().toString());
	}

	private String code(MvcTestResult result) {
		return api.body(result).get("code").asString();
	}

	private JsonNode expect(MvcTestResult result, int status) {
		int actual = result.getResponse().getStatus();
		if (actual != status) {
			throw new AssertionError("Expected " + status + " but got " + actual + ": " + api.body(result));
		}
		return api.body(result);
	}

	private static UUID id(JsonNode node) {
		return UUID.fromString(node.get("id").asString());
	}

}
