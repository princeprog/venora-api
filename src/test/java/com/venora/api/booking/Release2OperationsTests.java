package com.venora.api.booking;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import com.venora.api.booking.application.HoldExpiry;
import com.venora.api.booking.application.Reminders;
import com.venora.api.messaging.application.NotificationSender;
import com.venora.api.platform.application.OutboxDispatcher;
import com.venora.api.support.Fixtures.Person;
import com.venora.api.support.Fixtures.ReadyVenue;
import com.venora.api.support.IntegrationTest;

import jakarta.servlet.http.Cookie;
import tools.jackson.databind.JsonNode;

/**
 * Release 2 operations: reminders, QR check-in, counted stock, guest change requests with consent, the detailed
 * reports and the activity history.
 */
class Release2OperationsTests extends IntegrationTest {

	private static final String WEDNESDAY = "2027-03-03";

	private static final String THURSDAY = "2027-03-04";

	private static final String FRIDAY = "2027-03-05";

	@Autowired
	Reminders reminders;

	@Autowired
	HoldExpiry expiry;

	@Autowired
	OutboxDispatcher dispatcher;

	@Autowired
	NotificationSender sender;

	@Test
	void theReminderGoesOutOnceADayAheadAndItsQrCodeChecksTheGuestIn() {
		ReadyVenue venue = fixtures.readyVenue("remind");
		Cookie owner = venue.owner().session();
		JsonNode ahead = fixtures.guestHold(venue, WEDNESDAY, "18:00", 60, "ana@example.com");
		JsonNode sameDay = fixtures.guestHold(venue, "2027-03-01", "20:00", 60, "ben@example.com");
		JsonNode unpaid = fixtures.guestHold(venue, WEDNESDAY, "20:00", 60, "cara@example.com");
		confirm(ahead, owner, "GC-R1");
		confirm(sameDay, owner, "GC-R2");

		JsonNode page = expect(api.get("/api/v1/booking-links/" + token(ahead), null), 200);
		String code = "VENORA:" + ahead.get("reference").asString();
		assertThat(page.get("checkInCode").asString()).isEqualTo(code);
		assertThat(expect(api.get("/api/v1/booking-links/" + token(unpaid), null), 200).get("checkInCode").isNull())
			.isTrue();

		// Nothing is due 58 hours ahead. The same-day booking never gets one: its confirmation just arrived.
		assertThat(reminders.sendDue()).isZero();
		clock.setManila("2027-03-01T19:30");
		assertThat(reminders.sendDue()).isZero();
		clock.setManila("2027-03-02T18:00");
		assertThat(reminders.sendDue()).isEqualTo(1);
		assertThat(reminders.sendDue()).isZero();
		clock.setManila("2027-03-02T18:30");
		assertThat(reminders.sendDue()).isZero();
		JsonNode payload = json(jdbc.sql("select payload::text from platform.outbox_events where topic = 'booking.reminder'")
			.query(String.class)
			.single());
		assertThat(payload.get("checkInCode").asString()).isEqualTo(code);
		dispatcher.dispatchPending();
		sender.sendDue();
		String sent = jdbc.sql("select subject || ' ' || body from messaging.notifications where template = 'booking.reminder'")
			.query(String.class)
			.single();
		assertThat(sent).startsWith("Tomorrow:").contains("show the QR code").contains(ahead.get("reference").asString());
		assertThat(jdbc.sql("select destination from messaging.notifications where template = 'booking.reminder'")
			.query(String.class)
			.single()).isEqualTo("ana@example.com");

		// The desk scans the code when check-in opens; a second scan finds the same check-in.
		String scan = "/api/v1/businesses/" + venue.id() + "/check-ins/scan";
		clock.setManila("2027-03-03T16:30");
		owner = fixtures.signIn(venue.owner().email()).session();
		assertThat(code(api.post(scan, Map.of("code", code), owner), 409)).isEqualTo("check_in_not_open");
		clock.setManila("2027-03-03T17:30");
		assertThat(api.post(scan, Map.of("code", "VENORA:ZZZZZZ"), owner)).hasStatus(404);
		Person stranger = fixtures.person("stranger@example.com", "Stranger");
		assertThat(api.post(scan, Map.of("code", code), stranger.session())).hasStatus(403);
		JsonNode checkedIn = expect(api.post(scan, Map.of("code", code.toLowerCase()), owner), 200);
		assertThat(checkedIn.get("alreadyCheckedIn").asBoolean()).isFalse();
		assertThat(checkedIn.get("booking").get("state").asString()).isEqualTo("checked_in");
		assertThat(expect(api.post(scan, Map.of("code", code), owner), 200).get("alreadyCheckedIn").asBoolean())
			.isTrue();
		assertThat(jdbc.sql("select method from booking.check_ins").query(String.class).single()).isEqualTo("qr");
		assertThat(expect(api.get("/api/v1/booking-links/" + token(ahead), null), 200).get("checkInCode").asString())
			.isEqualTo(code);
	}

	@Test
	void countedStockIsTakenByAHoldAndReturnedWhenTheBookingEndsUnused() {
		ReadyVenue venue = fixtures.readyVenue("stock");
		Cookie owner = venue.owner().session();
		String base = "/api/v1/businesses/" + venue.id();
		UUID water = id(expect(api.post(base + "/branches/" + venue.branchId() + "/extras", Map.of("name", "Water",
				"kind", "consumable", "price", 2500, "unitsRequired", 1, "depositEligible", false), owner), 201));
		UUID ball = id(expect(api.post(base + "/branches/" + venue.branchId() + "/extras", Map.of("name", "Ball",
				"kind", "rental", "price", 5000, "unitsRequired", 1, "depositEligible", false), owner), 201));
		String stock = base + "/extras/" + water + "/stock";

		assertThat(expect(api.get(stock, owner), 200).get("onHand").isNull()).isTrue();
		assertThat(code(api.post(base + "/extras/" + ball + "/stock", Map.of("reason", "restock", "quantity", 3),
				owner), 400)).isEqualTo("invalid_input");
		Person rita = fixtures.staff(venue.venue(), "rita@example.com", "receptionist", List.of(venue.branchId()));
		assertThat(api.post(stock, Map.of("reason", "restock", "quantity", 5), rita.session())).hasStatus(403);
		assertThat(expect(api.post(stock, Map.of("reason", "restock", "quantity", 5, "note", "Delivery"), owner), 200)
			.get("onHand")
			.asInt()).isEqualTo(5);

		JsonNode tooMany = expect(quoteWith(venue, WEDNESDAY, "18:00", water, 6), 409);
		assertThat(tooMany.get("code").asString()).isEqualTo("out_of_stock");
		assertThat(tooMany.get("onHand").asInt()).isEqualTo(5);

		// A hold takes four; only one is left for the next guest until the hold lapses.
		JsonNode hold = holdWith(venue, WEDNESDAY, "18:00", water, 4, "ana@example.com");
		assertThat(hold.get("state").asString()).isEqualTo("held");
		assertThat(onHand(stock, owner)).isEqualTo(1);
		assertThat(code(quoteWith(venue, WEDNESDAY, "20:00", water, 2), 409)).isEqualTo("out_of_stock");
		expect(quoteWith(venue, WEDNESDAY, "20:00", water, 1), 201);
		clock.advance(Duration.ofMinutes(16));
		assertThat(expiry.expireDue()).isEqualTo(1);
		assertThat(onHand(stock, owner)).isEqualTo(5);

		// A count records the difference; a canceled booking gives its units back once.
		JsonNode counted = expect(api.post(stock, Map.of("reason", "count", "quantity", 3, "note", "Two leaked"), owner),
				200);
		assertThat(counted.get("onHand").asInt()).isEqualTo(3);
		JsonNode second = holdWith(venue, WEDNESDAY, "20:00", water, 2, "ben@example.com");
		assertThat(onHand(stock, owner)).isEqualTo(1);
		expect(api.post("/api/v1/bookings/" + second.get("reservationId").asString() + "/cancel",
				Map.of("reason", "Guest called"), owner), 200);
		JsonNode after = expect(api.get(stock, owner), 200);
		assertThat(after.get("onHand").asInt()).isEqualTo(3);
		List<String> movements = new ArrayList<>();
		after.get("movements").forEach(m -> movements.add(m.get("reason").asString() + m.get("quantity").asInt()));
		assertThat(movements).containsExactlyInAnyOrder("restock5", "sale-4", "return4", "count-2", "sale-2",
				"return2");
		assertThat(api.post("/api/v1/bookings/" + second.get("reservationId").asString() + "/cancel",
				Map.of("reason", "Again"), owner).getResponse().getStatus()).isGreaterThanOrEqualTo(400);
		assertThat(onHand(stock, owner)).isEqualTo(3);
	}

	@Test
	void aGuestAsksToMoveWithConsentAndStaffApproveAtTheAgreedPrice() {
		ReadyVenue venue = fixtures.readyVenue("change");
		Cookie owner = venue.owner().session();
		JsonNode hold = fixtures.guestHold(venue, WEDNESDAY, "18:00", 60, "ana@example.com");
		confirm(hold, owner, "GC-C1");
		String link = "/api/v1/booking-links/" + token(hold);
		Map<String, Object> friday = Map.of("date", FRIDAY, "start", "18:00");

		JsonNode preview = expect(api.post(link + "/change-preview", friday, null), 200);
		assertThat(preview.get("currentRental").asLong()).isEqualTo(45000);
		assertThat(preview.get("newRental").asLong()).isEqualTo(60000);
		assertThat(preview.get("difference").asLong()).isEqualTo(15000);
		assertThat(code(api.post(link + "/change-preview", Map.of("date", WEDNESDAY, "start", "18:00"), null), 409))
			.isEqualTo("no_change");

		String check = verifiedChange(link, "ana@example.com");
		Map<String, Object> request = new HashMap<>(friday);
		request.put("contactCheckId", check);
		request.put("reason", "Our league moved the game");
		JsonNode noConsent = expect(api.post(link + "/change-requests", request, null), 409);
		assertThat(noConsent.get("code").asString()).isEqualTo("consent_required");
		assertThat(noConsent.get("difference").asLong()).isEqualTo(15000);
		request.put("consent", true);
		JsonNode asked = expect(api.post(link + "/change-requests", request, null), 201);
		assertThat(asked.get("state").asString()).isEqualTo("proposed");
		assertThat(code(api.post(link + "/change-requests", request, null), 409)).isEqualTo("contact_not_verified");

		JsonNode pending = expect(api.get(link, null), 200).get("pendingChange");
		assertThat(pending.get("date").asString()).isEqualTo(FRIDAY);
		assertThat(pending.get("start").asString()).isEqualTo("18:00");
		assertThat(pending.get("difference").asLong()).isEqualTo(15000);
		assertThat(jdbc.sql("select count(*) from platform.outbox_events where topic = 'booking.change_requested'")
			.query(Long.class)
			.single()).isEqualTo(1);

		String queue = "/api/v1/businesses/" + venue.id() + "/change-requests?branchId=" + venue.branchId();
		JsonNode listed = expect(api.get(queue, owner), 200);
		assertThat(listed).hasSize(1);
		assertThat(listed.get(0).get("withinPolicy").asBoolean()).isTrue();
		assertThat(listed.get(0).get("toDate").asString()).isEqualTo(FRIDAY);
		String changeId = listed.get(0).get("id").asString();
		String approve = "/api/v1/businesses/" + venue.id() + "/change-requests/" + changeId + "/approve";

		JsonNode moved = expect(api.post(approve, Map.of(), owner), 200);
		assertThat(moved.get("startsAt").asString()).isEqualTo("2027-03-05T10:00:00Z");
		JsonNode money = expect(api.get("/api/v1/bookings/" + hold.get("reservationId").asString() + "/money", owner),
				200);
		assertThat(money.get("total").asLong() + money.get("adjustments").asLong()).isEqualTo(60000);
		assertThat(money.get("balance").asLong()).isEqualTo(60000 - 22500);
		assertThat(code(api.post(approve, Map.of(), owner), 409)).isEqualTo("change_closed");
		assertThat(expect(api.get(queue, owner), 200)).isEmpty();
		assertThat(expect(api.get(link, null), 200).get("pendingChange").isNull()).isTrue();
		expect(fixtures.quote(venue.spaceId(), WEDNESDAY, "18:00", 60), 201);
		assertThat(code(fixtures.quote(venue.spaceId(), FRIDAY, "18:00", 60), 409)).isEqualTo("slot_taken");

		List<String> kinds = new ArrayList<>();
		expect(api.get("/api/v1/bookings/" + hold.get("reservationId").asString() + "/history", owner), 200)
			.forEach(h -> kinds.add(h.get("kind").asString()));
		assertThat(kinds).contains("move_requested", "move");
		JsonNode activity = expect(api.get("/api/v1/businesses/" + venue.id() + "/activity?subjectId="
				+ hold.get("reservationId").asString(), owner), 200);
		List<String> actions = new ArrayList<>();
		activity.get("entries").forEach(e -> actions.add(e.get("action").asString()));
		assertThat(actions).contains("booking.change_approved", "booking.confirmed", "booking.held");
	}

	@Test
	void aNewerRequestReplacesTheOpenOneAndADeclineKeepsTheBookingAndTellsTheGuest() {
		ReadyVenue venue = fixtures.readyVenue("change-decline");
		Cookie owner = venue.owner().session();
		JsonNode hold = fixtures.guestHold(venue, WEDNESDAY, "18:00", 60, "ana@example.com");
		String link = "/api/v1/booking-links/" + token(hold);
		Map<String, Object> thursday = new HashMap<>(Map.of("date", THURSDAY, "start", "18:00"));
		thursday.put("contactCheckId", verifiedChange(link, "ana@example.com"));
		assertThat(code(api.post(link + "/change-requests", thursday, null), 409)).isEqualTo("invalid_state");
		confirm(hold, owner, "GC-D1");

		expect(api.post(link + "/change-requests", thursday, null), 201);
		clock.advance(Duration.ofMinutes(1));
		Map<String, Object> later = new HashMap<>(Map.of("date", THURSDAY, "start", "19:00"));
		later.put("contactCheckId", verifiedChange(link, "ana@example.com"));
		expect(api.post(link + "/change-requests", later, null), 201);
		List<String> states = jdbc.sql("select state from booking.reservation_changes order by consent_at")
			.query(String.class)
			.list();
		assertThat(states).containsExactly("rejected", "proposed");

		Person rita = fixtures.staff(venue.venue(), "rita@example.com", "receptionist", List.of(venue.branchId()));
		String queue = "/api/v1/businesses/" + venue.id() + "/change-requests?branchId=" + venue.branchId();
		JsonNode listed = expect(api.get(queue, rita.session()), 200);
		assertThat(listed).hasSize(1);
		assertThat(listed.get(0).get("toStart").asString()).isEqualTo("19:00");
		String decline = "/api/v1/businesses/" + venue.id() + "/change-requests/" + listed.get(0).get("id").asString()
				+ "/decline";
		assertThat(code(api.post(decline, Map.of("reason", " "), owner), 400)).isEqualTo("invalid_input");
		JsonNode declined = expect(api.post(decline, Map.of("reason", "League night on Thursday"), rita.session()),
				200);
		assertThat(declined.get("state").asString()).isEqualTo("rejected");
		assertThat(declined.get("decisionNote").asString()).isEqualTo("League night on Thursday");

		JsonNode page = expect(api.get(link, null), 200);
		assertThat(page.get("pendingChange").isNull()).isTrue();
		assertThat(page.get("startsAt").asString()).isEqualTo("2027-03-03T10:00:00Z");
		JsonNode notice = json(jdbc
			.sql("select payload::text from platform.outbox_events where topic = 'booking.change_declined'")
			.query(String.class)
			.single());
		assertThat(notice.get("reason").asString()).isEqualTo("League night on Thursday");
		dispatcher.dispatchPending();
		sender.sendDue();
		assertThat(jdbc.sql("select body from messaging.notifications where template = 'booking.change_declined'")
			.query(String.class)
			.single()).contains("League night on Thursday");
	}

	@Test
	void detailedReportsShowRecoveredTimeChannelsAndTheRefundWorkflow() {
		ReadyVenue venue = fixtures.readyVenue("detail");
		Cookie owner = venue.owner().session();
		String base = "/api/v1/businesses/" + venue.id();
		String range = "?from=2027-03-01&to=2027-03-07";

		// Ana pays her deposit, then cancels 58 hours ahead: the whole deposit is owed back.
		JsonNode ana = fixtures.guestHold(venue, WEDNESDAY, "18:00", 60, "ana@example.com");
		confirm(ana, owner, "GC-A1");
		String check = expect(api.post("/api/v1/booking-links/" + token(ana) + "/cancel-code", Map.of(), null), 201)
			.get("id")
			.asString();
		expect(api.post("/api/v1/contact-checks/" + check + "/verify", Map.of("code", codes.lastCode("ana@example.com")),
				null), 200);
		expect(api.post("/api/v1/booking-links/" + token(ana) + "/cancel",
				Map.of("contactCheckId", check, "reason", "Rain"), null), 200);

		// Half of her hour is sold again online and booked by phone at the desk; another hold lapses unpaid.
		clock.advance(Duration.ofMinutes(5));
		JsonNode ben = fixtures.guestHold(venue, WEDNESDAY, "18:30", 60, "ben@example.com");
		confirm(ben, owner, "GC-B1");
		JsonNode phone = expect(api.post(base + "/bookings",
				Map.of("quoteId", id(expect(fixtures.quote(venue.spaceId(), THURSDAY, "09:00", 120), 201)), "source",
						"phone", "name", "Carlo", "phone", "0917 555 0199"),
				owner, Map.of("Idempotency-Key", UUID.randomUUID().toString())), 201);
		confirm(phone, owner, "GC-P1");
		fixtures.guestHold(venue, FRIDAY, "09:00", 60, "dina@example.com");
		clock.advance(Duration.ofMinutes(16));
		expiry.expireDue();

		JsonNode cancellations = expect(api.get(base + "/reports/cancellations" + range, owner), 200);
		JsonNode row = cancellations.get("rows").get(0);
		assertThat(row.get("reference").asString()).isEqualTo(ana.get("reference").asString());
		assertThat(row.get("canceledBy").asString()).isEqualTo("guest");
		assertThat(row.get("reason").asString()).isEqualTo("Rain");
		assertThat(row.get("noticeHours").asLong()).isEqualTo(58);
		assertThat(row.get("recoveredMinutes").asLong()).isEqualTo(30);
		assertThat(row.get("recoveredBy").get(0).asString()).isEqualTo(ben.get("reference").asString());
		assertThat(row.get("value").asLong()).isEqualTo(45000);
		JsonNode totals = cancellations.get("totals");
		assertThat(totals.get("canceled").asInt()).isEqualTo(1);
		assertThat(totals.get("lostMinutes").asLong()).isEqualTo(60);
		assertThat(totals.get("recoveredBp").asInt()).isEqualTo(5000);
		assertThat(totals.get("refunded").asLong()).isZero();
		assertThat(cancellations.get("days").get(0).get("date").asString()).isEqualTo(WEDNESDAY);

		JsonNode sources = expect(api.get(base + "/reports/sources" + range, owner), 200);
		Map<String, JsonNode> bySource = new HashMap<>();
		sources.get("bySource").forEach(s -> bySource.put(s.get("source").asString(), s));
		assertThat(bySource.get("online").get("booked").asInt()).isEqualTo(1);
		assertThat(bySource.get("online").get("lost").asInt()).isEqualTo(1);
		assertThat(bySource.get("online").get("expired").asInt()).isEqualTo(1);
		assertThat(bySource.get("phone").get("booked").asInt()).isEqualTo(1);
		assertThat(bySource.get("phone").get("minutes").asLong()).isEqualTo(120);
		assertThat(bySource.get("phone").get("bookedBp").asInt()).isEqualTo(5000);
		assertThat(sources.get("booked").asInt()).isEqualTo(2);

		// The refund moves through approval and payout; the report follows it.
		JsonNode refunds = expect(api.get(base + "/reports/refunds" + range, owner), 200);
		assertThat(refunds.get("rows")).hasSize(1);
		JsonNode refund = refunds.get("rows").get(0);
		assertThat(refund.get("state").asString()).isEqualTo("pending");
		assertThat(refund.get("amount").asLong()).isEqualTo(22500);
		assertThat(refund.get("method").asString()).isEqualTo("gcash");
		String refundId = refund.get("refundId").asString();
		expect(api.post("/api/v1/refunds/" + refundId + "/approve", Map.of("note", "Rain policy"), owner), 200);
		clock.advance(Duration.ofHours(3));
		expect(api.post("/api/v1/refunds/" + refundId + "/complete", Map.of("reference", "GC-REFUND-1"), owner,
				Map.of("Idempotency-Key", UUID.randomUUID().toString())), 200);
		refunds = expect(api.get(base + "/reports/refunds" + range, owner), 200);
		assertThat(refunds.get("rows").get(0).get("state").asString()).isEqualTo("completed");
		assertThat(refunds.get("rows").get(0).get("hoursToComplete").asLong()).isEqualTo(3);
		assertThat(refunds.get("medianHoursToComplete").asLong()).isEqualTo(3);
		Map<String, Integer> byState = new HashMap<>();
		refunds.get("byState").forEach(s -> byState.put(s.get("state").asString(), s.get("count").asInt()));
		assertThat(byState).containsEntry("completed", 1).containsEntry("pending", 0);
		assertThat(expect(api.get(base + "/reports/cancellations" + range, owner), 200).get("totals").get("refunded")
			.asLong()).isEqualTo(22500);

		MvcTestResult csv = api.get(base + "/reports/cancellations/export" + range, owner);
		assertThat(csv).hasStatus(200);
		assertThat(csv.getResponse().getContentType()).startsWith("text/csv");
		String text = new String(csv.getResponse().getContentAsByteArray(), java.nio.charset.StandardCharsets.UTF_8);
		assertThat(text).startsWith("Reference,Branch,Space,Channel,State").contains(ana.get("reference").asString())
			.contains(",225.00,");
		assertThat(api.get(base + "/reports/sources/export" + range, owner)).hasStatus(200);
		assertThat(api.get(base + "/reports/refunds/export" + range, owner)).hasStatus(200);

		// Receptionists see no reports; the Starter plan has the basic reports only.
		Person rita = fixtures.staff(venue.venue(), "rita@example.com", "receptionist", List.of(venue.branchId()));
		assertThat(api.get(base + "/reports/cancellations" + range, rita.session())).hasStatus(403);
		ReadyVenue starter = fixtures.readyVenue("detail-starter", "starter");
		String starterBase = "/api/v1/businesses/" + starter.id();
		Cookie starterOwner = starter.owner().session();
		assertThat(code(api.get(starterBase + "/reports/sources" + range, starterOwner), 409))
			.isEqualTo("plan_feature_required");
		assertThat(api.get(starterBase + "/reports/refunds/export" + range, starterOwner)).hasStatus(409);
		expect(api.get(starterBase + "/reports/collections" + range, starterOwner), 200);
	}

	@Test
	void activityHistoryPagesNewestFirstAndBranchManagersSeeOnlyTheirBranches() {
		ReadyVenue venue = fixtures.readyVenue("activity");
		Cookie owner = venue.owner().session();
		String base = "/api/v1/businesses/" + venue.id();
		UUID talisay = fixtures.branch(venue.venue(), "Talisay");
		Person mia = fixtures.staff(venue.venue(), "mia@example.com", "manager", List.of(venue.branchId()));
		Person rita = fixtures.staff(venue.venue(), "rita@example.com", "receptionist", List.of(venue.branchId()));
		JsonNode ana = fixtures.guestHold(venue, WEDNESDAY, "18:00", 60, "ana@example.com");
		expect(api.post("/api/v1/bookings/" + ana.get("reservationId").asString() + "/cancel",
				Map.of("reason", "Double booked by phone"), owner), 200);

		// Pages follow each other without gaps or repeats.
		List<String> ids = new ArrayList<>();
		List<String> times = new ArrayList<>();
		String cursor = null;
		int pages = 0;
		do {
			JsonNode page = expect(api.get(base + "/activity?limit=4" + (cursor == null ? "" : "&cursor=" + cursor),
					owner), 200);
			page.get("entries").forEach(e -> {
				ids.add(e.get("id").asString());
				times.add(e.get("at").asString());
			});
			cursor = page.get("nextCursor").isNull() ? null : page.get("nextCursor").asString();
			pages++;
		}
		while (cursor != null && pages < 50);
		assertThat(pages).isGreaterThan(2);
		assertThat(new HashSet<>(ids)).hasSameSizeAs(ids);
		List<String> sorted = new ArrayList<>(times);
		sorted.sort(java.util.Comparator.comparing(java.time.Instant::parse).reversed());
		assertThat(times).isEqualTo(sorted);
		JsonNode all = expect(api.get(base + "/activity?limit=200", owner), 200);
		assertThat(all.get("entries")).hasSize(ids.size());

		JsonNode canceled = null;
		Set<String> kinds = new HashSet<>();
		for (JsonNode e : all.get("entries")) {
			kinds.add(e.get("subjectKind").asString());
			if ("booking.canceled".equals(e.get("action").asString())) {
				canceled = e;
			}
		}
		assertThat(kinds).contains("reservation", "invitation", "branch", "space");
		assertThat(canceled).isNotNull();
		assertThat(canceled.get("reason").asString()).isEqualTo("Double booked by phone");
		assertThat(canceled.get("actorName").asString()).isNotBlank();
		assertThat(canceled.get("before").get("state").asString()).isEqualTo("held");
		assertThat(canceled.get("reference").asString()).isEqualTo(ana.get("reference").asString());

		// A manager assigned to Banilad sees Banilad's records only; a receptionist sees none.
		JsonNode mine = expect(api.get(base + "/activity?limit=200", mia.session()), 200);
		assertThat(mine.get("entries")).isNotEmpty();
		mine.get("entries").forEach(e -> {
			assertThat(e.get("branchId").asString()).isEqualTo(venue.branchId().toString());
			assertThat(e.get("subjectKind").asString()).isNotEqualTo("invitation");
		});
		assertThat(all.get("entries").toString()).contains(talisay.toString());
		assertThat(mine.get("entries").toString()).doesNotContain(talisay.toString());
		assertThat(api.get(base + "/activity", rita.session())).hasStatus(403);
		assertThat(code(api.get(base + "/activity?cursor=nope", owner), 400)).isEqualTo("invalid_input");
		assertThat(code(api.get(base + "/activity?limit=500", owner), 400)).isEqualTo("invalid_input");
		JsonNode filtered = expect(api.get(base + "/activity?subjectKind=reservation", owner), 200);
		filtered.get("entries").forEach(e -> assertThat(e.get("subjectKind").asString()).isEqualTo("reservation"));
	}

	private void confirm(JsonNode hold, Cookie staff, String reference) {
		JsonNode paid = expect(api.post("/api/v1/bookings/" + hold.get("reservationId").asString() + "/payments",
				Map.of("method", "gcash", "amount", hold.get("deposit").asLong(), "reference", reference), staff,
				Map.of("Idempotency-Key", UUID.randomUUID().toString())), 201);
		assertThat(paid.get("bookingState").asString()).isEqualTo("confirmed");
	}

	private String verifiedChange(String link, String email) {
		String check = expect(api.post(link + "/change-code", Map.of(), null), 201).get("id").asString();
		expect(api.post("/api/v1/contact-checks/" + check + "/verify", Map.of("code", codes.lastCode(email)), null),
				200);
		return check;
	}

	private MvcTestResult quoteWith(ReadyVenue venue, String date, String start, UUID extra, int quantity) {
		return api.post("/api/v1/quotes", Map.of("spaceId", venue.spaceId(), "date", date, "start", start,
				"durationMin", 60, "extras", List.of(Map.of("serviceId", extra, "quantity", quantity))), null);
	}

	private JsonNode holdWith(ReadyVenue venue, String date, String start, UUID extra, int quantity, String email) {
		UUID checkId = fixtures.verifiedEmail(venue.slug(), email);
		UUID quoteId = id(expect(quoteWith(venue, date, start, extra, quantity), 201));
		return expect(fixtures.hold(quoteId, checkId, "Guest " + email, UUID.randomUUID().toString()), 201);
	}

	private int onHand(String stock, Cookie owner) {
		return expect(api.get(stock, owner), 200).get("onHand").asInt();
	}

	private JsonNode json(String text) {
		return json.readTree(text);
	}

	private UUID id(JsonNode body) {
		return UUID.fromString(body.get("id").asString());
	}

	private static String token(JsonNode hold) {
		return hold.get("linkToken").asString();
	}

	private JsonNode expect(MvcTestResult result, int status) {
		assertThat(result).as(() -> String.valueOf(api.body(result))).hasStatus(status);
		return api.body(result);
	}

	private String code(MvcTestResult result, int status) {
		return expect(result, status).get("code").asString();
	}

}
