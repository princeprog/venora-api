package com.venora.api.customer;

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

import com.venora.api.booking.application.HoldExpiry;
import com.venora.api.support.Fixtures.ReadyVenue;
import com.venora.api.support.IntegrationTest;

import jakarta.servlet.http.Cookie;
import tools.jackson.databind.JsonNode;

/**
 * Release 3: memberships and vouchers on the price, customer profiles with notes and merging, custom branding by
 * plan, the downgrade preview, split payments, and the release goal (a second owner sees only their own records).
 */
class Release3AcceptanceTests extends IntegrationTest {

	private static final String FRIDAY = "2027-03-05";

	private static final byte[] PNG = { (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13 };

	@Autowired
	HoldExpiry expiry;

	@Test
	void aMembershipAndAVoucherDiscountTheRentalAndTheDeposit() {
		ReadyVenue venue = fixtures.readyVenue("members");
		Cookie owner = venue.owner().session();
		String base = "/api/v1/businesses/" + venue.id();
		fixtures.guestHold(venue, FRIDAY, "10:00", 60, "ana@example.com");
		UUID ana = customerId(venue, "ana@example.com");
		expect(api.post(base + "/customers/" + ana + "/memberships", Map.of("name", "Gold", "validFrom", "2027-03-01",
				"validTo", "2027-03-31", "discountBps", 2000), owner), 201);
		JsonNode voucher = expect(api.post(base + "/vouchers", Map.of("code", "summer-100", "kind", "amount", "value",
				10000, "endsAt", "2027-04-01T00:00:00Z", "maxUses", 1, "perGuest", 1), owner), 201);
		assertThat(voucher.get("code").asString()).isEqualTo("SUMMER-100");
		assertThat(voucher.get("status").asString()).isEqualTo("open");
		assertThat(api.post(base + "/vouchers", Map.of("code", "SUMMER-100", "kind", "amount", "value", 500, "endsAt",
				"2027-04-01T00:00:00Z"), owner)).hasStatus(409);

		UUID anaCheck = fixtures.verifiedEmail(venue.slug(), "ana@example.com");
		JsonNode quote = expect(quote(venue, "18:00", anaCheck, "summer-100"), 201);
		assertThat(quote.get("forGuest").asBoolean()).isTrue();
		assertThat(quote.get("voucherCode").asString()).isEqualTo("SUMMER-100");
		assertThat(amounts(quote)).containsEntry("Membership: Gold", -12000L).containsEntry("Voucher SUMMER-100", -10000L);
		assertThat(quote.get("total").asLong()).isEqualTo(38000);
		assertThat(quote.get("deposit").asLong()).isEqualTo(19000);

		UUID benCheck = fixtures.verifiedEmail(venue.slug(), "ben@example.com");
		JsonNode notBen = expect(fixtures.hold(id(quote), benCheck, "Ben", UUID.randomUUID().toString()), 409);
		assertThat(notBen.get("code").asString()).isEqualTo("quote_for_other_guest");
		JsonNode hold = expect(fixtures.hold(id(quote), anaCheck, "Ana", UUID.randomUUID().toString()), 201);
		assertThat(hold.get("total").asLong()).isEqualTo(38000);
		assertThat(hold.get("deposit").asLong()).isEqualTo(19000);
		assertThat(redemption(hold)).isEqualTo("held");

		JsonNode usedUp = expect(quote(venue, "20:00", benCheck, "SUMMER-100"), 400);
		assertThat(usedUp.get("errors").get("voucherCode").asString()).contains("used up");
		assertThat(expect(quote(venue, "20:00", benCheck, "NOPE-1"), 400).get("errors").get("voucherCode").asString())
			.contains("not valid");

		clock.advance(Duration.ofMinutes(16));
		expiry.expireDue();
		assertThat(redemption(hold)).isEqualTo("released");

		JsonNode benQuote = expect(quote(venue, "20:00", benCheck, "SUMMER-100"), 201);
		assertThat(benQuote.get("total").asLong()).isEqualTo(50000);
		assertThat(amounts(benQuote)).doesNotContainKey("Membership: Gold");
		JsonNode benHold = expect(fixtures.hold(id(benQuote), benCheck, "Ben", UUID.randomUUID().toString()), 201);
		assertThat(benHold.get("deposit").asLong()).isEqualTo(25000);
		expect(api.post("/api/v1/bookings/" + reservation(benHold) + "/payments",
				Map.of("method", "gcash", "amount", 25000, "reference", "GC-R3-1"), owner,
				Map.of("Idempotency-Key", UUID.randomUUID().toString())), 201);
		assertThat(redemption(benHold)).isEqualTo("used");
		JsonNode detail = expect(api.get(base + "/vouchers/" + voucher.get("id").asString(), owner), 200);
		assertThat(detail.get("voucher").get("uses").asLong()).isEqualTo(1);
		assertThat(detail.get("voucher").get("status").asString()).isEqualTo("used_up");
		assertThat(detail.get("redemptions")).hasSize(2);
	}

	@Test
	void staffMergeDuplicateGuestsAndNotesStayInternal() {
		ReadyVenue venue = fixtures.readyVenue("profiles");
		Cookie owner = venue.owner().session();
		String base = "/api/v1/businesses/" + venue.id();
		JsonNode online = fixtures.guestHold(venue, FRIDAY, "10:00", 60, "ana@example.com");
		expect(deskBooking(venue, "12:00", "Ana Cruz", "0917 123 4567", owner), 201);
		assertThat(expect(api.get(base + "/customers", owner), 200).get("customers")).hasSize(2);
		UUID byEmail = customerId(venue, "ana@example.com");
		UUID byPhone = customerId(venue, "0917 123 4567");
		assertThat(byPhone).isNotEqualTo(byEmail);

		var desk = fixtures.staff(venue.venue(), "desk@profiles.test", "receptionist", List.of(venue.branchId()));
		JsonNode note = expect(api.post(base + "/customers/" + byEmail + "/notes", Map.of("note", "Prefers the left hoop"),
				desk.session()), 201);
		assertThat(note.get("authorName").asString()).isNotBlank();
		assertThat(api.post(base + "/customers/" + byEmail + "/memberships", Map.of("name", "Gold", "validFrom",
				"2027-03-01", "discountBps", 1000), desk.session())).hasStatus(403);

		Map<String, Object> taken = new HashMap<>();
		taken.put("name", "Ana Cruz");
		taken.put("email", "ana@example.com");
		taken.put("phone", "0917 123 4567");
		JsonNode inUse = expect(api.patch(base + "/customers/" + byEmail, taken, owner), 409);
		assertThat(inUse.get("code").asString()).isEqualTo("contact_in_use");
		assertThat(inUse.get("customerId").asString()).isEqualTo(byPhone.toString());

		JsonNode merged = expect(api.post(base + "/customers/" + byEmail + "/merge",
				Map.of("duplicateId", byPhone, "reason", "Same person, booked by phone"), owner), 200);
		assertThat(merged.get("email").asString()).isEqualTo("ana@example.com");
		assertThat(merged.get("phone").isNull()).isFalse();
		assertThat(merged.get("merged")).hasSize(1);
		assertThat(merged.get("bookings")).hasSize(2);
		assertThat(merged.get("notes")).hasSize(1);
		assertThat(expect(api.get(base + "/customers", owner), 200).get("customers")).hasSize(1);
		assertThat(expect(api.patch(base + "/customers/" + byPhone, taken, owner), 409).get("code").asString())
			.isEqualTo("customer_merged");
		assertThat(jdbc.sql("select count(*) from platform.activity_logs where action = 'customer.merged'")
			.query(Long.class).single()).isEqualTo(1);

		JsonNode again = expect(deskBooking(venue, "14:00", "Ana C.", "0917 123 4567", owner), 201);
		assertThat(jdbc.sql("select customer_id from booking.reservations where id = :id")
			.param("id", reservation(again)).query(UUID.class).single()).isEqualTo(byEmail);

		assertThat(api.body(api.get("/api/v1/venues/profiles", null)).toString()).doesNotContain("left hoop");
		assertThat(api.body(api.get("/api/v1/booking-links/" + online.get("linkToken").asString(), null)).toString())
			.doesNotContain("left hoop");
	}

	@Test
	void customBrandingNeedsTheBusinessPlanAndADowngradeKeepsRecords() {
		ReadyVenue pro = fixtures.readyVenue("brand-pro");
		JsonNode refused = expect(api.put("/api/v1/businesses/" + pro.id() + "/branding",
				Map.of("brandColor", "#1d4ed8"), pro.owner().session()), 409);
		assertThat(refused.get("code").asString()).isEqualTo("plan_feature_required");

		ReadyVenue biz = fixtures.readyVenue("brand-biz", "business");
		Cookie owner = biz.owner().session();
		String base = "/api/v1/businesses/" + biz.id();
		assertThat(expect(api.put(base + "/branding", Map.of("brandColor", "#FFEE00"), owner), 400).get("errors")
			.get("brandColor").asString()).contains("hard to read");
		expect(api.put(base + "/branding", Map.of("brandColor", "#1D4ED8", "welcomeText", "Welcome to the courts"),
				owner), 200);
		var upload = mvc.put()
			.uri(base + "/logo")
			.multipart()
			.file(new MockMultipartFile("file", "logo.png", "image/png", PNG))
			.cookie(owner)
			.with(csrf())
			.exchange();
		assertThat(upload).hasStatusOk();
		JsonNode page = api.body(api.get("/api/v1/venues/brand-biz", null));
		assertThat(page.get("branding").get("brandColor").asString()).isEqualTo("#1d4ed8");
		assertThat(page.get("branding").get("welcomeText").asString()).isEqualTo("Welcome to the courts");
		String logoUrl = page.get("logoUrl").asString();
		assertThat(logoUrl).startsWith("/api/v1/venues/brand-biz/logo?v=");
		assertThat(api.get(logoUrl, null)).hasStatusOk().hasContentType("image/png");

		for (String name : List.of("Court B", "Court C")) {
			expect(api.post(base + "/spaces", Map.of("branchId", biz.branchId(), "name", name, "sport", "basketball",
					"capacity", 10, "baseHourly", 45000), owner), 201);
		}
		JsonNode preview = expect(api.get(base + "/subscription/plan-change?planCode=starter", owner), 200);
		assertThat(preview.get("overLimits")).hasSize(1);
		assertThat(preview.get("overLimits").get(0).get("key").asString()).isEqualTo("spaces");
		assertThat(preview.get("overLimits").get(0).get("current").asLong()).isEqualTo(3);
		assertThat(preview.get("overLimits").get(0).get("limit").asInt()).isEqualTo(2);
		List<String> lost = new ArrayList<>();
		preview.get("featuresLost").forEach(f -> lost.add(f.get("key").asString()));
		assertThat(lost).contains("custom_branding", "waitlist", "series", "advanced_analytics");

		expect(api.put(base + "/subscription/plan", Map.of("planCode", "starter"), owner), 200);
		assertThat(api.body(api.get("/api/v1/venues/brand-biz", null)).get("branding").isNull()).isTrue();
		assertThat(jdbc.sql("select count(*) from venue.spaces where business_id = :b").param("b", biz.id())
			.query(Long.class).single()).isEqualTo(3);
		assertThat(api.post(base + "/spaces", Map.of("branchId", biz.branchId(), "name", "Court D", "sport",
				"basketball", "capacity", 10, "baseHourly", 45000), owner)).hasStatus(409);
		JsonNode kept = expect(api.get(base + "/branding", owner), 200);
		assertThat(kept.get("brandColor").asString()).isEqualTo("#1d4ed8");
		assertThat(kept.get("customAllowed").asBoolean()).isFalse();
	}

	@Test
	void splitPaymentsCountOnceAndOrganizerSharesNeverTouchTheVenueBalance() {
		ReadyVenue venue = fixtures.readyVenue("split");
		Cookie owner = venue.owner().session();
		JsonNode hold = fixtures.guestHold(venue, FRIDAY, "18:00", 60, "org@example.com");
		String link = hold.get("linkToken").asString();
		UUID reservationId = reservation(hold);

		JsonNode created = expect(api.post("/api/v1/booking-links/" + link + "/split", Map.of("recipient", "venue",
				"shares", List.of(Map.of("label", "Ben", "amount", 30000), Map.of("label", "Cara", "amount", 30000))),
				null), 201);
		assertThat(created.get("created")).hasSize(2);
		String ben = shareToken(created.get("created").get(0));
		String cara = shareToken(created.get("created").get(1));
		JsonNode tooMuch = expect(api.post("/api/v1/booking-links/" + link + "/split",
				Map.of("recipient", "venue", "shares", List.of(Map.of("label", "Dan", "amount", 100))), null), 409);
		assertThat(tooMuch.get("code").asString()).isEqualTo("shares_exceed_balance");
		JsonNode toOrganizer = expect(api.post("/api/v1/booking-links/" + link + "/split",
				Map.of("recipient", "organizer", "shares", List.of(Map.of("label", "Dan", "amount", 15000))), null), 201);
		UUID danShare = UUID.fromString(toOrganizer.get("created").get(0).get("id").asString());

		JsonNode share = expect(api.get("/api/v1/shares/" + ben, null), 200);
		assertThat(share.get("amountDue").asLong()).isEqualTo(30000);
		assertThat(share.get("recipient").asString()).isEqualTo("venue");
		assertThat(share.get("paymentInstructions").get("gcash").asString()).contains("0917");
		assertThat(share.toString()).doesNotContain("org@example.com").doesNotContain("Guest ");

		JsonNode sent = expect(shareProof(ben, "Ben", "GC-BEN-1"), 201);
		assertThat(sent.get("state").asString()).isEqualTo("under_review");
		assertThat(shareProof(ben, "Ben", "GC-BEN-2")).hasStatus(409);
		expect(api.post("/api/v1/payment-attempts/" + attemptFor("GC-BEN-1") + "/review",
				Map.of("decision", "approve"), owner), 200);
		assertThat(expect(api.get("/api/v1/shares/" + ben, null), 200).get("state").asString()).isEqualTo("paid");
		assertThat(jdbc.sql("select state from booking.reservations where id = :id").param("id", reservationId)
			.query(String.class).single()).isEqualTo("confirmed");

		JsonNode afterDan = expect(api.post("/api/v1/booking-links/" + link + "/split/" + danShare + "/received",
				Map.of("payerName", "Dan", "reference", "cash at the court"), null), 200);
		assertThat(afterDan.get("paidToVenue").asLong()).isEqualTo(30000);
		assertThat(afterDan.get("balance").asLong()).isEqualTo(30000);
		assertThat(jdbc.sql("select count(*) from payment.payments where reservation_id = :id")
			.param("id", reservationId).query(Long.class).single()).isEqualTo(1);
		assertThat(jdbc.sql("select count(*) from play.contributions where state = 'confirmed' and payment_id is not null")
			.query(Long.class).single()).isEqualTo(1);

		expect(shareProof(cara, "Cara", "GC-CARA-1"), 201);
		expect(api.post("/api/v1/payment-attempts/" + attemptFor("GC-CARA-1") + "/review",
				Map.of("decision", "reject", "reason", "Amount not received"), owner), 200);
		JsonNode caraAgain = expect(api.get("/api/v1/shares/" + cara, null), 200);
		assertThat(caraAgain.get("state").asString()).isEqualTo("open");
		assertThat(caraAgain.get("notice").asString()).contains("could not confirm");

		JsonNode staff = expect(api.get("/api/v1/businesses/" + venue.id() + "/bookings/" + reservationId + "/shares",
				owner), 200);
		assertThat(staff).hasSize(3);
		JsonNode money = expect(api.get("/api/v1/bookings/" + reservationId + "/money", owner), 200);
		assertThat(money.get("paid").asLong()).isEqualTo(30000);
		assertThat(money.get("balance").asLong()).isEqualTo(30000);
	}

	@Test
	void aSecondOwnerSeesOnlyTheirOwnRecords() {
		ReadyVenue first = fixtures.readyVenue("first-owner");
		fixtures.guestHold(first, FRIDAY, "10:00", 60, "ana@example.com");
		UUID ana = customerId(first, "ana@example.com");
		expect(api.post("/api/v1/businesses/" + first.id() + "/vouchers", Map.of("code", "FIRST-10", "kind", "percent",
				"value", 1000, "endsAt", "2027-04-01T00:00:00Z"), first.owner().session()), 201);

		ReadyVenue second = fixtures.readyVenue("second-owner");
		Cookie other = second.owner().session();
		String mine = "/api/v1/businesses/" + second.id();
		String theirs = "/api/v1/businesses/" + first.id();
		assertThat(api.get(theirs + "/customers", other)).hasStatus(403);
		assertThat(api.get(theirs + "/customers/" + ana, other)).hasStatus(403);
		assertThat(api.get(theirs + "/vouchers", other)).hasStatus(403);
		assertThat(api.get(theirs + "/memberships", other)).hasStatus(403);
		assertThat(api.get(mine + "/customers/" + ana, other)).hasStatus(404);
		assertThat(expect(api.get(mine + "/customers", other), 200).get("customers")).isEmpty();
		assertThat(expect(api.get(mine + "/vouchers", other), 200)).isEmpty();
		assertThat(api.post(mine + "/customers/" + ana + "/notes", Map.of("note", "Hi"), other)).hasStatus(404);
		assertThat(api.post("/api/v1/quotes", Map.of("spaceId", second.spaceId(), "date", FRIDAY, "start", "10:00",
				"durationMin", 60, "customerId", ana), other)).hasStatus(404);
		assertThat(expect(quote(second, "12:00", fixtures.verifiedEmail(second.slug(), "ana@example.com"),
				"FIRST-10"), 400).get("errors").get("voucherCode").asString()).contains("not valid");
	}

	// ----- Helpers

	private MvcTestResult quote(ReadyVenue venue, String start, UUID checkId, String voucherCode) {
		Map<String, Object> body = new HashMap<>();
		body.put("spaceId", venue.spaceId());
		body.put("date", FRIDAY);
		body.put("start", start);
		body.put("durationMin", 60);
		body.put("contactCheckId", checkId);
		body.put("voucherCode", voucherCode);
		return api.post("/api/v1/quotes", body, null);
	}

	private MvcTestResult deskBooking(ReadyVenue venue, String start, String name, String phone, Cookie session) {
		UUID quote = fixtures.id(fixtures.quote(venue.spaceId(), FRIDAY, start, 60));
		return api.post("/api/v1/businesses/" + venue.id() + "/bookings",
				Map.of("quoteId", quote, "source", "phone", "name", name, "phone", phone), session,
				Map.of("Idempotency-Key", UUID.randomUUID().toString()));
	}

	private MvcTestResult shareProof(String token, String payer, String reference) {
		return mvc.post()
			.uri("/api/v1/shares/" + token + "/proof")
			.multipart()
			.file(new MockMultipartFile("file", "proof.png", "image/png", PNG))
			.param("payerName", payer)
			.param("method", "gcash")
			.param("reference", reference)
			.header("Idempotency-Key", UUID.randomUUID().toString())
			.with(csrf())
			.exchange();
	}

	private UUID attemptFor(String reference) {
		return jdbc.sql("select id from payment.payment_attempts where reference = :ref")
			.param("ref", reference)
			.query(UUID.class)
			.single();
	}

	private UUID customerId(ReadyVenue venue, String query) {
		JsonNode page = expect(api.get("/api/v1/businesses/" + venue.id() + "/customers?q=" + query,
				venue.owner().session()), 200);
		assertThat(page.get("customers")).hasSize(1);
		return UUID.fromString(page.get("customers").get(0).get("id").asString());
	}

	private String redemption(JsonNode hold) {
		return jdbc.sql("select state from customer.voucher_redemptions where reservation_id = :id")
			.param("id", reservation(hold))
			.query(String.class)
			.single();
	}

	private static Map<String, Long> amounts(JsonNode quote) {
		Map<String, Long> map = new HashMap<>();
		quote.get("lines").forEach(l -> map.put(l.get("label").asString(), l.get("amount").asLong()));
		return map;
	}

	private static String shareToken(JsonNode created) {
		String link = created.get("link").asString();
		return link.substring(link.lastIndexOf('/') + 1);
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

	private static UUID reservation(JsonNode hold) {
		return UUID.fromString(hold.get("reservationId").asString());
	}

}
