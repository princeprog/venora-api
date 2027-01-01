package com.venora.api.venue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import com.venora.api.shared.money.Money;
import com.venora.api.support.Fixtures;
import com.venora.api.support.Fixtures.Venue;
import com.venora.api.support.IntegrationTest;
import com.venora.api.venue.application.Minutes;
import com.venora.api.venue.application.ScheduleService;

import jakarta.servlet.http.Cookie;

class VenueSetupTests extends IntegrationTest {

	private static final byte[] PNG = { (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 0, 0, 0, 13, 'I', 'H', 'D',
			'R' };

	@Autowired
	ScheduleService schedule;

	@Test
	void anOwnerSetsUpTestsAndPublishesTheBookingPage() {
		var ready = fixtures.readyVenue("banilad");

		var checklist = api.body(api.get(base(ready.id()) + "/setup", ready.owner().session()));
		var page = api.get("/api/v1/venues/banilad", null);

		assertThat(checklist.get("published").asBoolean()).isTrue();
		assertThat(checklist.get("readyToPublish").asBoolean()).isTrue();
		assertThat(page).hasStatusOk();
		var court = api.body(page).get("branches").get(0).get("spaces").get(0);
		assertThat(court.get("name").asString()).isEqualTo("Court A");
		assertThat(court.get("policy").get("depositBps").asInt()).isEqualTo(5000);
		assertThat(api.body(page).get("branches").get(0).get("hours").get(0).get("closes").asString())
			.isEqualTo("24:00");
	}

	@Test
	void theBookingPageStaysPrivateUntilSetupIsDone() {
		Venue venue = fixtures.venue("talisay");
		Cookie owner = venue.owner().session();
		UUID branch = fixtures.branch(venue, "Talisay");
		UUID space = createSpace(venue, branch, "Court 1");

		var early = api.post(base(venue.id()) + "/publish", Map.of("published", true), owner);
		var spaceEarly = api.post(base(venue.id()) + "/spaces/" + space + "/publish", Map.of("published", true), owner);

		assertThat(early).hasStatus(409);
		assertThat(api.body(early).get("code").asString()).isEqualTo("setup_incomplete");
		assertThat(api.body(early).get("missing").toString()).contains("profile", "paymentInstructions", "hours",
				"policies", "publishedSpace");
		assertThat(spaceEarly).hasStatus(409);
		assertThat(api.body(spaceEarly).get("missing").toString()).contains("opening hours", "booking rules");
		assertThat(api.get("/api/v1/venues/talisay", null)).hasStatus(404);
	}

	@Test
	void theStarterPlanAllowsTwoSpaces() {
		Venue venue = fixtures.venue("small", "starter");
		UUID branch = fixtures.branch(venue, "Main");
		createSpace(venue, branch, "Court 1");
		createSpace(venue, branch, "Court 2");

		var third = api.post(base(venue.id()) + "/spaces",
				Map.of("branchId", branch, "name", "Court 3", "capacity", 10, "baseHourly", 30000),
				venue.owner().session());

		assertThat(third).hasStatus(409);
		assertThat(api.body(third).get("code").asString()).isEqualTo("plan_limit");
	}

	@Test
	void halfCourtsShareTheFullCourtsSection() {
		Venue venue = fixtures.venue("shared");
		UUID branch = fixtures.branch(venue, "Main");
		var full = api.body(api.post(base(venue.id()) + "/spaces",
				Map.of("branchId", branch, "name", "Full court", "capacity", 10, "baseHourly", 80000),
				venue.owner().session()));
		String section = full.get("resourceIds").get(0).asString();

		var half = api.post(base(venue.id()) + "/spaces", Map.of("branchId", branch, "name", "Half court A",
				"capacity", 5, "baseHourly", 45000, "resourceIds", List.of(section)), venue.owner().session());
		var other = fixtures.branch(venue, "Other");
		var elsewhere = api.post(base(venue.id()) + "/spaces", Map.of("branchId", other, "name", "Court X",
				"capacity", 5, "baseHourly", 45000, "resourceIds", List.of(section)), venue.owner().session());

		assertThat(half).hasStatus(201);
		assertThat(api.body(half).get("resourceIds").get(0).asString()).isEqualTo(section);
		assertThat(elsewhere).hasStatus(400);
	}

	@Test
	void overlappingHoursAreRejectedAndChangesKeepHistory() {
		var ready = fixtures.readyVenue("hours");
		Cookie owner = ready.owner().session();
		String hours = base(ready.id()) + "/branches/" + ready.branchId() + "/hours";

		var overlap = api.put(hours, Map.of("effectiveFrom", "2027-04-01", "periods",
				List.of(period(1, "06:00", "12:00"), period(1, "11:00", "20:00"))), owner);
		var changed = api.put(hours, Map.of("effectiveFrom", "2027-04-01", "periods", week("08:00", "22:00")), owner);

		assertThat(overlap).hasStatus(400);
		assertThat(changed).hasStatusOk();
		var march = api.body(api.get(hours + "?on=2027-03-31", owner));
		var april = api.body(api.get(hours + "?on=2027-04-01", owner));
		assertThat(march.get(0).get("opens").asString()).isEqualTo("06:00");
		assertThat(march.get(0).get("effectiveTo").asString()).isEqualTo("2027-03-31");
		assertThat(april.get(0).get("opens").asString()).isEqualTo("08:00");
		assertThat(schedule.openPeriods(ready.spaceId(), LocalDate.parse("2027-04-05")))
			.containsExactly(new Minutes(480, 1320));
	}

	@Test
	void aSpaceExceptionWinsOverABranchExceptionAndWeeklyHours() {
		var ready = fixtures.readyVenue("closures");
		Cookie owner = ready.owner().session();
		String exceptions = base(ready.id()) + "/branches/" + ready.branchId() + "/exceptions";

		api.post(exceptions, Map.of("localDate", "2027-03-10", "closed", true, "reason", "Town fiesta"), owner);
		var resurfacing = api.body(api.post(exceptions, Map.of("spaceId", ready.spaceId(), "localDate", "2027-03-10",
				"closed", false, "opens", "18:00", "closes", "21:00", "reason", "Open late after the fiesta"), owner));

		assertThat(schedule.openPeriods(ready.spaceId(), LocalDate.parse("2027-03-10")))
			.containsExactly(new Minutes(1080, 1260));
		assertThat(schedule.openPeriods(ready.spaceId(), LocalDate.parse("2027-03-11")))
			.containsExactly(new Minutes(360, 1440));

		api.post(base(ready.id()) + "/calendar-exceptions/" + resurfacing.get("id").asString() + "/deactivate",
				Map.of("reason", "Plans changed"), owner);
		assertThat(schedule.openPeriods(ready.spaceId(), LocalDate.parse("2027-03-10"))).isEmpty();
	}

	@Test
	void policiesAreVersionedByStartDate() {
		var ready = fixtures.readyVenue("rules");
		Cookie owner = ready.owner().session();
		String policies = base(ready.id()) + "/spaces/" + ready.spaceId() + "/policies";
		var next = new java.util.HashMap<>(Fixtures.policy("2027-06-01"));
		next.put("depositBps", 10000);

		var added = api.post(policies, next, owner);
		var oddDuration = new java.util.HashMap<>(Fixtures.policy("2027-06-01"));
		oddDuration.put("minDurationMin", 45);

		assertThat(added).hasStatus(201);
		assertThat(api.body(added).get("version").asInt()).isEqualTo(2);
		assertThat(api.post(policies, oddDuration, owner)).hasStatus(400);
		assertThat(api.body(api.get(policies, owner)).get(1).get("depositBps").asInt()).isEqualTo(5000);
	}

	@Test
	void thePriceBoundaryExampleSplitsAtTheRateChange() {
		var ready = fixtures.readyVenue("prices");

		var price = api.body(api.get(base(ready.id()) + "/spaces/" + ready.spaceId()
				+ "/price?startsAt=2027-03-05T16:00:00&endsAt=2027-03-05T19:00:00", ready.owner().session()));

		assertThat(price.get("total").asLong()).isEqualTo(165000);
		assertThat(price.get("lines")).hasSize(2);
		assertThat(price.get("lines").get(0).get("amount").asLong()).isEqualTo(45000);
		assertThat(price.get("lines").get(1).get("amount").asLong()).isEqualTo(120000);
		assertThat(Money.percent(price.get("total").asLong(), 5000)).isEqualTo(82500);
	}

	@Test
	void equalPrioritiesThatOverlapAreRejectedAndSpecialDatesWin() {
		var ready = fixtures.readyVenue("ties");
		Cookie owner = ready.owner().session();
		String rules = base(ready.id()) + "/spaces/" + ready.spaceId() + "/pricing-rules";

		var tie = api.post(rules, Map.of("name", "Friday night", "priority", 10, "weekday", 5, "starts", "20:00",
				"ends", "24:00", "hourlyRate", 70000, "validFrom", "2027-03-01"), owner);
		var higher = api.post(rules, Map.of("name", "Friday night", "priority", 20, "weekday", 5, "starts", "20:00",
				"ends", "24:00", "hourlyRate", 70000, "validFrom", "2027-03-01"), owner);
		var holiday = api.post(rules, Map.of("name", "Holiday", "priority", 0, "specialDate", "2027-03-05", "starts",
				"06:00", "ends", "24:00", "hourlyRate", 50000, "validFrom", "2027-03-01"), owner);

		assertThat(tie).hasStatus(400);
		assertThat(higher).hasStatus(201);
		assertThat(api.body(higher).get("ends").asString()).isEqualTo("24:00");
		assertThat(holiday).hasStatus(201);
		var holidayPrice = api.body(api.get(base(ready.id()) + "/spaces/" + ready.spaceId()
				+ "/price?startsAt=2027-03-05T21:00:00&endsAt=2027-03-05T23:00:00", owner));
		var nextFriday = api.body(api.get(base(ready.id()) + "/spaces/" + ready.spaceId()
				+ "/price?startsAt=2027-03-12T21:00:00&endsAt=2027-03-13T01:00:00", owner));
		assertThat(holidayPrice.get("total").asLong()).isEqualTo(100000);
		// 21-24 "Friday night" (priority 20 beats the peak's 10) at 700 an hour, then 00-01 Saturday at the base 450.
		assertThat(nextFriday.get("total").asLong()).isEqualTo(3 * 70000 + 45000);
		assertThat(nextFriday.get("lines")).hasSize(2);
	}

	@Test
	void endedRulesStopApplyingWithoutChangingThePast() {
		var ready = fixtures.readyVenue("ending");
		Cookie owner = ready.owner().session();
		var rule = api.body(api.get(base(ready.id()) + "/spaces/" + ready.spaceId() + "/pricing-rules", owner)).get(0);
		String end = base(ready.id()) + "/pricing-rules/" + rule.get("id").asString() + "/end";

		assertThat(api.post(end, Map.of("lastDay", "2027-02-01", "reason", "typo"), owner)).hasStatus(400);
		assertThat(api.post(end, Map.of("lastDay", "2027-03-10", "reason", "New prices"), owner)).hasStatusOk();
		var after = api.body(api.get(base(ready.id()) + "/spaces/" + ready.spaceId()
				+ "/price?startsAt=2027-03-12T17:00:00&endsAt=2027-03-12T18:00:00", owner));
		assertThat(after.get("total").asLong()).isEqualTo(45000);
	}

	@Test
	void thePublicPageShowsNoPrivateDetails() throws Exception {
		var ready = fixtures.readyVenue("private");
		fixtures.staff(ready.venue(), "desk@private.test", "receptionist", List.of(ready.branchId()));

		String page = api.get("/api/v1/venues/private", null).getResponse().getContentAsString();

		assertThat(page).doesNotContain("owner@private.test", "desk@private.test", "ownerEmail", "memberId",
				"note");
	}

	@Test
	void receptionistsCannotChangeSetup() {
		var ready = fixtures.readyVenue("roles");
		var desk = fixtures.staff(ready.venue(), "desk@roles.test", "receptionist", List.of(ready.branchId()));

		var attempt = api.post(base(ready.id()) + "/spaces",
				Map.of("branchId", ready.branchId(), "name", "Court B", "capacity", 10, "baseHourly", 45000),
				desk.session());
		var rules = api.get(base(ready.id()) + "/spaces/" + ready.spaceId() + "/pricing-rules", desk.session());

		assertThat(attempt).hasStatus(403);
		assertThat(rules).hasStatusOk();
	}

	@Test
	void photosMustBeRealImagesAndArePublicOnlyWhenPublished() throws Exception {
		Venue venue = fixtures.venue("photos");
		UUID branch = fixtures.branch(venue, "Main");
		UUID space = createSpace(venue, branch, "Court 1");
		String uri = base(venue.id()) + "/spaces/" + space + "/images";

		var fake = upload(uri, new MockMultipartFile("file", "court.png", "image/png", "<svg/>".getBytes()),
				venue.owner().session());
		var real = upload(uri, new MockMultipartFile("file", "court.png", "image/png", PNG), venue.owner().session());

		assertThat(fake).hasStatus(400);
		assertThat(real).hasStatus(201);
		String url = api.body(real).get("url").asString();
		assertThat(api.get(url, null)).hasStatus(401);
		var asOwner = api.get(url, venue.owner().session());
		assertThat(asOwner).hasStatusOk();
		assertThat(asOwner.getResponse().getContentType()).isEqualTo("image/png");
		assertThat(asOwner.getResponse().getContentAsByteArray()).isEqualTo(PNG);
	}

	private MvcTestResult upload(String uri, MockMultipartFile file, Cookie session) {
		return mvc.post().uri(uri).multipart().file(file).with(csrf()).cookie(session).exchange();
	}

	private UUID createSpace(Venue venue, UUID branch, String name) {
		var result = api.post(base(venue.id()) + "/spaces",
				Map.of("branchId", branch, "name", name, "capacity", 10, "baseHourly", 30000), venue.owner().session());
		assertThat(result).hasStatus(201);
		return UUID.fromString(api.body(result).get("id").asString());
	}

	private static String base(UUID businessId) {
		return "/api/v1/businesses/" + businessId;
	}

	private static Map<String, Object> period(int weekday, String opens, String closes) {
		return Map.of("weekday", weekday, "opens", opens, "closes", closes);
	}

	private static List<Map<String, Object>> week(String opens, String closes) {
		List<Map<String, Object>> list = new ArrayList<>();
		for (int day = 1; day <= 7; day++) {
			list.add(period(day, opens, closes));
		}
		return list;
	}

}
