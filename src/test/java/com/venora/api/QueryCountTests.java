package com.venora.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import com.venora.api.support.Fixtures.Person;
import com.venora.api.support.Fixtures.ReadyVenue;
import com.venora.api.support.IntegrationTest;

import jakarta.persistence.EntityManagerFactory;
import jakarta.servlet.http.Cookie;
import tools.jackson.databind.JsonNode;

/**
 * Lists must not run a query per row (N+1). Each test reads a list with one row, adds rows, and reads it again: the
 * number of statements Hibernate prepares stays the same. Plain SQL reads (reports) are not counted here; they are
 * single statements by construction.
 */
class QueryCountTests extends IntegrationTest {

	private static final String TODAY = "2027-03-01";

	private static final String FRIDAY = "2027-03-05";

	private static final byte[] PNG = { (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13 };

	@Autowired
	EntityManagerFactory entityManagers;

	@Test
	void theDeskListsReadTheSameStatementsForTwoBookingsOrFive() {
		// Today at the venue (the test clock starts at 08:00 in Manila), so the front desk lists them too.
		ReadyVenue venue = fixtures.readyVenue("counts");
		Cookie owner = venue.owner().session();
		String base = "/api/v1/businesses/" + venue.id();
		String reservations = base + "/reservations?from=2027-02-28T16:00:00Z&to=2027-03-01T16:00:00Z";
		String calendar = base + "/calendar?branchId=" + venue.branchId() + "&date=" + TODAY;
		String frontDesk = base + "/front-desk?branchId=" + venue.branchId();
		String proofs = base + "/payment-attempts";
		String customers = base + "/customers";
		List<String> lists = List.of(reservations, calendar, frontDesk, proofs, customers);

		// One booking waits for its proof to be checked; the other is confirmed with a payment at the desk.
		bookWithProof(venue, "10:00", "a@example.com");
		bookAndPay(venue, "11:00", "b@example.com");
		Map<String, Long> two = new HashMap<>();
		for (String uri : lists) {
			two.put(uri, statements(() -> ok(api.get(uri, owner))));
		}

		bookWithProof(venue, "13:00", "c@example.com");
		bookWithProof(venue, "15:00", "d@example.com");
		bookAndPay(venue, "17:00", "e@example.com");
		assertThat(ok(api.get(reservations, owner))).hasSize(5);
		assertThat(ok(api.get(proofs, owner))).hasSize(3);
		assertThat(ok(api.get(frontDesk, owner)).get("arrivals")).hasSize(2);
		assertThat(ok(api.get(customers, owner)).get("customers")).hasSize(5);
		for (String uri : lists) {
			assertThat(statements(() -> ok(api.get(uri, owner)))).as(uri).isEqualTo(two.get(uri));
		}
	}

	@Test
	void playReadsTheSameStatementsForOneGameOrThree() {
		JsonNode first = openGame("play-a", "org-a@example.com");
		Person organizer = fixtures.signIn("org-a@example.com");
		String game = "/api/v1/play/games/" + first.get("id").asString();
		join(game, "p1@example.com", "P One");

		long discoverOne = statements(() -> ok(api.get("/api/v1/play/games", null)));
		long organizerOne = statements(() -> ok(api.get(game, organizer.session())));

		openGame("play-b", "org-b@example.com");
		openGame("play-c", "org-c@example.com");
		join(game, "p2@example.com", "P Two");
		join(game, "p3@example.com", "P Three");

		assertThat(ok(api.get("/api/v1/play/games", null))).hasSize(3);
		assertThat(ok(api.get(game, organizer.session())).get("organizer").get("roster")).hasSize(3);
		assertThat(statements(() -> ok(api.get("/api/v1/play/games", null)))).isEqualTo(discoverOne);
		assertThat(statements(() -> ok(api.get(game, organizer.session())))).isEqualTo(organizerOne);
	}

	// ----- Helpers

	private long statements(Supplier<JsonNode> read) {
		Statistics stats = entityManagers.unwrap(SessionFactory.class).getStatistics();
		stats.clear();
		read.get();
		return stats.getPrepareStatementCount();
	}

	private void bookAndPay(ReadyVenue venue, String start, String email) {
		JsonNode hold = fixtures.guestHold(venue, TODAY, start, 60, email);
		assertThat(api.post("/api/v1/bookings/" + hold.get("reservationId").asString() + "/payments",
				Map.of("method", "gcash", "amount", hold.get("deposit").asLong(), "reference",
						"GC-DESK-" + start.replace(":", "")),
				venue.owner().session(),
				Map.of("Idempotency-Key", UUID.randomUUID().toString())))
			.hasStatus(201);
	}

	private void bookWithProof(ReadyVenue venue, String start, String email) {
		JsonNode hold = fixtures.guestHold(venue, TODAY, start, 60, email);
		MvcTestResult proof = mvc.post()
			.uri("/api/v1/checkout/" + hold.get("linkToken").asString() + "/proofs")
			.multipart()
			.file(new MockMultipartFile("file", "proof.png", "image/png", PNG))
			.param("method", "gcash")
			.param("amount", String.valueOf(hold.get("deposit").asLong()))
			.param("reference", "GC-" + start.replace(":", ""))
			.header("Idempotency-Key", UUID.randomUUID().toString())
			.with(csrf())
			.exchange();
		assertThat(proof).hasStatus(201);
	}

	/** A published venue whose confirmed 6 PM booking is an open game of four places. */
	private JsonNode openGame(String slug, String organizerEmail) {
		ReadyVenue venue = fixtures.readyVenue(slug);
		Person organizer = player(organizerEmail, "Organizer " + slug);
		JsonNode hold = fixtures.guestHold(venue, FRIDAY, "18:00", 60, organizerEmail);
		UUID reservationId = UUID.fromString(hold.get("reservationId").asString());
		assertThat(api.post("/api/v1/bookings/" + reservationId + "/payments",
				Map.of("method", "gcash", "amount", hold.get("deposit").asLong(), "reference", "GC-" + slug),
				venue.owner().session(), Map.of("Idempotency-Key", UUID.randomUUID().toString())))
			.hasStatus(201);
		Map<String, Object> body = new HashMap<>();
		body.put("bookingToken", hold.get("linkToken").asString());
		body.put("sport", "Basketball");
		body.put("level", "all");
		body.put("limit", 4);
		body.put("joining", "open");
		body.put("share", 5000);
		body.put("recipient", "venue");
		MvcTestResult created = api.post("/api/v1/play/games", body, organizer.session());
		assertThat(created).hasStatus(201);
		JsonNode game = api.body(created);
		assertThat(game.get("state").asString()).isEqualTo("open");
		return game;
	}

	private void join(String game, String email, String name) {
		assertThat(api.post(game + "/join", null, player(email, name).session())).hasStatus(200);
	}

	private Person player(String email, String name) {
		Person p = fixtures.person(email, name);
		assertThat(api.put("/api/v1/play/profile",
				Map.of("displayName", name, "sports", List.of("Basketball")), p.session()))
			.hasStatus(200);
		return p;
	}

	private JsonNode ok(MvcTestResult result) {
		assertThat(result).hasStatus(200);
		return api.body(result);
	}

}
