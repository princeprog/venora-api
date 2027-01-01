package com.venora.api.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import com.venora.api.support.Fixtures.Person;
import com.venora.api.support.Fixtures.ReadyVenue;
import com.venora.api.support.IntegrationTest;

import jakarta.servlet.http.Cookie;
import tools.jackson.databind.JsonNode;

/**
 * Reports (guide p. 15) and the Release 1 goal (p. 26): a receptionist runs a shift and reconciles a deposit and a
 * final balance without a second schedule, and both payments show in the day's collections.
 */
class ReportAcceptanceTests extends IntegrationTest {

	private static final byte[] PNG = { (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13 };

	@Test
	void releaseOneGoalAReceptionistReconcilesTheDepositAndTheFinalBalance() {
		ReadyVenue venue = fixtures.readyVenue("pilot");
		Person rita = fixtures.staff(venue.venue(), "rita@example.com", "receptionist", List.of(venue.branchId()));
		String base = "/api/v1/businesses/" + venue.id();

		clock.setManila("2027-03-05T09:00");
		JsonNode hold = fixtures.guestHold(venue, "2027-03-05", "18:00", 60, "ana@example.com");
		UUID id = UUID.fromString(hold.get("reservationId").asString());
		assertThat(hold.get("total").asLong()).isEqualTo(60000);
		assertThat(hold.get("deposit").asLong()).isEqualTo(30000);
		expect(guestProof(hold.get("linkToken").asString(), 30000, "GC-PILOT-1"), 201);

		Cookie desk = fixtures.signIn(rita.email()).session();
		JsonNode shift = expect(api.post(base + "/shifts", Map.of("branchId", venue.branchId(), "openingCash", 100000),
				desk), 201);
		JsonNode queue = expect(api.get(base + "/payment-attempts?branchId=" + venue.branchId(), desk), 200);
		assertThat(queue).hasSize(1);
		JsonNode verified = expect(api.post("/api/v1/payment-attempts/" + queue.get(0).get("id").asString() + "/review",
				Map.of("decision", "approve"), desk), 200);
		assertThat(verified.get("bookingState").asString()).isEqualTo("confirmed");

		JsonNode frontDesk = expect(api.get(base + "/front-desk?branchId=" + venue.branchId(), desk), 200);
		JsonNode arrival = frontDesk.get("arrivals").get(0).get("booking");
		assertThat(arrival.get("reference").asString()).isEqualTo(hold.get("reference").asString());
		assertThat(arrival.get("balance").asLong()).isEqualTo(30000);

		clock.setManila("2027-03-05T17:50");
		desk = fixtures.signIn(rita.email()).session();
		JsonNode in = expect(api.post("/api/v1/bookings/" + id + "/check-in",
				Map.of("reference", hold.get("reference").asString()), desk), 200);
		assertThat(in.get("booking").get("balance").asLong()).isEqualTo(30000);
		JsonNode cash = expect(api.post("/api/v1/bookings/" + id + "/payments", body("cash", 30000, null), desk,
				Map.of("Idempotency-Key", UUID.randomUUID().toString())), 201);
		assertThat(cash.get("balance").asLong()).isZero();
		clock.setManila("2027-03-05T19:05");
		desk = fixtures.signIn(rita.email()).session();
		expect(api.post("/api/v1/bookings/" + id + "/complete", Map.of(), desk), 200);

		JsonNode closed = expect(api.post("/api/v1/shifts/" + shift.get("id").asString() + "/close",
				Map.of("counts", List.of(Map.of("method", "cash", "counted", 130000),
						Map.of("method", "gcash", "counted", 30000))), desk), 200);
		assertThat(closed.get("status").asString()).isEqualTo("closed");
		assertThat(jdbc.sql("select count(*) from platform.outbox_events where topic = 'shift.difference'")
			.query(Long.class).single()).isZero();

		assertThat(api.get(base + "/reports/collections?from=2027-03-05&to=2027-03-05", desk)).hasStatus(403);
		Cookie owner = fixtures.signIn(venue.owner().email()).session();
		JsonNode day = expect(api.get(base + "/reports/collections?from=2027-03-05&to=2027-03-05", owner), 200);
		assertThat(day.get("collected").asLong()).isEqualTo(60000);
		assertThat(day.get("net").asLong()).isEqualTo(60000);
		assertThat(day.get("byMethod")).hasSize(2);
		assertThat(day.get("rows").get(0).get("date").asString()).isEqualTo("2027-03-05");
		JsonNode outstanding = expect(api.get(base + "/reports/outstanding", owner), 200);
		assertThat(outstanding.get("balances")).isEmpty();
		JsonNode rentals = expect(api.get(base + "/reports/rentals?from=2027-03-05&to=2027-03-05", owner), 200);
		assertThat(rentals.get("totals").get("bookings").asInt()).isEqualTo(1);
		assertThat(rentals.get("totals").get("rental").asLong()).isEqualTo(60000);
	}

	@Test
	void aDepositCountsWhenPaidTheRentalWhenPlayedAndARefundOnItsOwnDate() {
		ReadyVenue venue = fixtures.readyVenue("months");
		String base = "/api/v1/businesses/" + venue.id();
		Cookie owner = venue.owner().session();
		subscribe(venue);
		expect(api.post(base + "/shifts", Map.of("branchId", venue.branchId(), "openingCash", 0), owner), 201);

		JsonNode played = fixtures.guestHold(venue, "2027-04-02", "18:00", 60, "ana@example.com");
		JsonNode canceled = fixtures.guestHold(venue, "2027-04-02", "20:00", 60, "ben@example.com");
		UUID playedId = UUID.fromString(played.get("reservationId").asString());
		UUID canceledId = UUID.fromString(canceled.get("reservationId").asString());
		deposit(playedId, owner, "GC-MAR-1");
		deposit(canceledId, owner, "GC-MAR-2");

		clock.setManila("2027-03-10T10:00");
		owner = fixtures.signIn(venue.owner().email()).session();
		expect(api.post("/api/v1/bookings/" + canceledId + "/cancel", Map.of("reason", "Team trip canceled"), owner),
				200);
		JsonNode owed = expect(api.get(base + "/reports/outstanding", owner), 200);
		assertThat(owed.get("refundsOwed")).hasSize(1);
		assertThat(owed.get("totalOwed").asLong()).isEqualTo(30000);
		assertThat(owed.get("balances")).hasSize(1);
		assertThat(owed.get("balances").get(0).get("balance").asLong()).isEqualTo(30000);
		assertThat(owed.get("balances").get(0).get("customerName").asString()).isNotBlank();
		String refundId = owed.get("refundsOwed").get(0).get("refundId").asString();
		expect(api.post("/api/v1/refunds/" + refundId + "/approve", Map.of("note", "Early cancellation"), owner), 200);

		clock.setManila("2027-03-12T15:00");
		owner = fixtures.signIn(venue.owner().email()).session();
		expect(api.post("/api/v1/refunds/" + refundId + "/complete", Map.of("reference", "GC-OUT-9"), owner,
				Map.of("Idempotency-Key", UUID.randomUUID().toString())), 200);

		clock.setManila("2027-04-02T17:45");
		owner = fixtures.signIn(venue.owner().email()).session();
		expect(api.post("/api/v1/bookings/" + playedId + "/check-in", Map.of(), owner), 200);
		expect(api.post("/api/v1/bookings/" + playedId + "/payments", body("cash", 30000, null), owner,
				Map.of("Idempotency-Key", UUID.randomUUID().toString())), 201);
		expect(api.post(base + "/blocks", Map.of("branchId", venue.branchId(), "spaceIds", List.of(venue.spaceId()),
				"startsAt", "2027-04-02T08:00", "endsAt", "2027-04-02T10:00", "reason", "Floor cleaning"), owner), 201);
		fixtures.guestHold(venue, "2027-04-02", "21:00", 60, "cy@example.com");
		clock.setManila("2027-04-02T19:10");
		owner = fixtures.signIn(venue.owner().email()).session();
		expect(api.post("/api/v1/bookings/" + playedId + "/complete", Map.of(), owner), 200);

		JsonNode march = expect(api.get(base + "/reports/collections?from=2027-03-01&to=2027-03-31", owner), 200);
		assertThat(march.get("collected").asLong()).isEqualTo(60000);
		assertThat(march.get("refunded").asLong()).isEqualTo(30000);
		assertThat(march.get("net").asLong()).isEqualTo(30000);
		assertThat(march.get("rows")).hasSize(2);
		assertThat(march.get("rows").get(0).get("date").asString()).isEqualTo("2027-03-01");
		assertThat(march.get("rows").get(1).get("date").asString()).isEqualTo("2027-03-12");
		assertThat(march.get("rows").get(1).get("refunded").asLong()).isEqualTo(30000);
		JsonNode april = expect(api.get(base + "/reports/collections?from=2027-04-01&to=2027-04-30", owner), 200);
		assertThat(april.get("net").asLong()).isEqualTo(30000);
		assertThat(april.get("byMethod").get(0).get("method").asString()).isEqualTo("cash");

		assertThat(expect(api.get(base + "/reports/rentals?from=2027-03-01&to=2027-03-31", owner), 200).get("rows"))
			.isEmpty();
		JsonNode rentals = expect(api.get(base + "/reports/rentals?from=2027-04-01&to=2027-04-30", owner), 200);
		assertThat(rentals.get("rows")).hasSize(1);
		assertThat(rentals.get("rows").get(0).get("date").asString()).isEqualTo("2027-04-02");
		assertThat(rentals.get("totals").get("rental").asLong()).isEqualTo(60000);
		assertThat(rentals.get("totals").get("cancellationFees").asLong()).isZero();

		JsonNode use = expect(api.get(base + "/reports/utilization?from=2027-04-02&to=2027-04-02", owner), 200);
		JsonNode row = use.get("rows").get(0);
		assertThat(row.get("sellableMinutes").asLong()).isEqualTo(18 * 60 - 120);
		assertThat(row.get("bookedMinutes").asLong()).isEqualTo(60);
		assertThat(row.get("usedMinutes").asLong()).isEqualTo(60);
		assertThat(row.get("bookedBp").asInt()).isEqualTo(625);

		JsonNode later = expect(api.get(base + "/reports/outstanding", owner), 200);
		assertThat(later.get("balances")).isEmpty();
		assertThat(later.get("refundsOwed")).isEmpty();

		MvcTestResult csv = api.get(base + "/reports/collections/export?from=2027-03-01&to=2027-03-31", owner);
		assertThat(csv).hasStatus(200);
		assertThat(csv.getResponse().getContentType()).startsWith("text/csv");
		assertThat(csv.getResponse().getHeader("Content-Disposition"))
			.contains("collections-2027-03-01-to-2027-03-31.csv");
		String text = new String(csv.getResponse().getContentAsByteArray(), java.nio.charset.StandardCharsets.UTF_8);
		assertThat(text.split("\r\n")).containsExactly(
				"Date,Branch,Method,Payments,Collected (PHP),Refunded (PHP),Net (PHP)",
				"2027-03-01,Banilad,gcash,2,600.00,0.00,600.00", "2027-03-12,Banilad,gcash,0,0.00,300.00,-300.00");
		assertThat(api.get(base + "/reports/nothing/export", owner)).hasStatus(404);
		assertThat(api.get(base + "/reports/collections?from=2027-03-31&to=2027-03-01", owner)).hasStatus(400);
	}

	@Test
	void aManagerSeesOnlyTheirBranchAndAStrangerNothing() {
		ReadyVenue venue = fixtures.readyVenue("branches");
		String base = "/api/v1/businesses/" + venue.id();
		UUID talisay = fixtures.branch(venue.venue(), "Talisay");
		Person manager = fixtures.staff(venue.venue(), "mika@example.com", "manager", List.of(talisay));
		Cookie owner = venue.owner().session();
		expect(api.post(base + "/shifts", Map.of("branchId", venue.branchId(), "openingCash", 0), owner), 201);
		JsonNode hold = fixtures.guestHold(venue, "2027-03-05", "18:00", 60, "ana@example.com");
		deposit(UUID.fromString(hold.get("reservationId").asString()), owner, "GC-B1");

		String march = "/reports/collections?from=2027-03-01&to=2027-03-31";
		assertThat(expect(api.get(base + march, owner), 200).get("collected").asLong()).isEqualTo(30000);
		Cookie mika = manager.session();
		assertThat(expect(api.get(base + march, mika), 200).get("rows")).isEmpty();
		assertThat(api.get(base + march + "&branchId=" + venue.branchId(), mika)).hasStatus(403);
		assertThat(api.get(base + "/reports/collections/export?from=2027-03-01&to=2027-03-31&branchId="
				+ venue.branchId(), mika)).hasStatus(403);
		assertThat(expect(api.get(base + "/reports/outstanding", mika), 200).get("balances")).isEmpty();
		assertThat(expect(api.get(base + "/reports/outstanding", owner), 200).get("balances")).hasSize(1);
		Person stranger = fixtures.person("stranger@example.com", "Stranger");
		assertThat(api.get(base + march, stranger.session())).hasStatus(403);
	}

	/** The owner pays the first invoice so the venue keeps taking bookings after the trial. */
	private void subscribe(ReadyVenue venue) {
		Cookie owner = venue.owner().session();
		JsonNode invoice = expect(api.post("/api/v1/businesses/" + venue.id() + "/invoices", Map.of(), owner), 200);
		JsonNode submitted = expect(mvc.post()
			.uri("/api/v1/invoices/" + invoice.get("id").asString() + "/payments")
			.multipart()
			.param("method", "bank_transfer")
			.param("amount", invoice.get("total").asString())
			.param("reference", "BANK-" + venue.slug())
			.header("Idempotency-Key", UUID.randomUUID().toString())
			.cookie(owner)
			.with(csrf())
			.exchange(), 201);
		expect(api.post("/api/v1/admin/subscription-payments/" + submitted.get("id").asString() + "/review",
				Map.of("decision", "approve"), venue.venue().admin().session()), 200);
	}

	private void deposit(UUID reservationId, Cookie owner, String reference) {
		JsonNode paid = expect(api.post("/api/v1/bookings/" + reservationId + "/payments",
				body("gcash", 30000, reference), owner, Map.of("Idempotency-Key", UUID.randomUUID().toString())), 201);
		assertThat(paid.get("bookingState").asString()).isEqualTo("confirmed");
	}

	private static Map<String, Object> body(String method, long amount, String reference) {
		Map<String, Object> body = new HashMap<>();
		body.put("method", method);
		body.put("amount", amount);
		body.put("reference", reference);
		return body;
	}

	private MvcTestResult guestProof(String token, long amount, String reference) {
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

	private JsonNode expect(MvcTestResult result, int status) {
		int actual = result.getResponse().getStatus();
		if (actual != status) {
			throw new AssertionError("Expected " + status + " but got " + actual + ": " + api.body(result));
		}
		return api.body(result);
	}

}
