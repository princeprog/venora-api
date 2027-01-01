package com.venora.api.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;

import org.springframework.boot.test.context.TestComponent;

import com.venora.api.identity.application.AccountService;

import jakarta.servlet.http.Cookie;

/** Builds common starting points through the public API, the way people would. */
@TestComponent
public class Fixtures {

	public static final String PASSWORD = "correct-horse-battery";

	private final AccountService accounts;

	private final RecordingCodeSender codes;

	private TestApi api;

	Fixtures(AccountService accounts, RecordingCodeSender codes) {
		this.accounts = accounts;
		this.codes = codes;
	}

	void use(TestApi api) {
		this.api = api;
	}

	public TestApi api() {
		return api;
	}

	/** A signed-in person with a fresh account. */
	public Person person(String email, String name) {
		var result = api.post("/api/v1/auth/register", Map.of("email", email, "name", name, "password", PASSWORD), null);
		assertThat(result).hasStatus(201);
		return new Person(UUID.fromString(api.body(result).get("id").asString()), email, TestApi.sessionCookie(result));
	}

	public Person signIn(String email) {
		var result = api.post("/api/v1/auth/login", Map.of("email", email, "password", PASSWORD), null);
		assertThat(result).hasStatus(200);
		return new Person(UUID.fromString(api.body(result).get("id").asString()), email, TestApi.sessionCookie(result));
	}

	public Person platformAdmin() {
		accounts.createPlatformAdminIfNone("admin@venora.test", "Venora Admin", PASSWORD);
		return signIn("admin@venora.test");
	}

	/** A pending business created by the platform admin, with the owner link not yet shared. */
	public UUID pendingBusiness(Person admin, String slug, String planCode) {
		var result = api.post("/api/v1/admin/businesses", Map.of("name", "Venue " + slug, "slug", slug, "type",
				"badminton", "ownerName", "Owner", "ownerEmail", "owner@" + slug + ".test", "planCode", planCode),
				admin.session());
		assertThat(result).hasStatus(201);
		return UUID.fromString(api.body(result).get("id").asString());
	}

	/** Owner link for a pending business. Returns the raw token. */
	public Link ownerLink(Person admin, UUID businessId) {
		var result = api.post("/api/v1/admin/businesses/" + businessId + "/invites", Map.of("inviteeName", "Owner"),
				admin.session());
		assertThat(result).hasStatus(201);
		return Link.of(api.body(result));
	}

	public UUID accept(Person person, String token) {
		var result = api.post("/api/v1/invitations/accept", Map.of("token", token), person.session());
		assertThat(result).hasStatusOk();
		return UUID.fromString(api.body(result).get("id").asString());
	}

	public void approve(Person decider, UUID invitationId) {
		assertThat(api.post("/api/v1/invitations/" + invitationId + "/approve", null, decider.session())).hasStatusOk();
	}

	/** An active business on the given plan with an approved owner. */
	public Venue venue(String slug, String planCode) {
		Person admin = platformAdmin();
		UUID businessId = pendingBusiness(admin, slug, planCode);
		Link link = ownerLink(admin, businessId);
		Person owner = person("owner@" + slug + ".test", "Owner of " + slug);
		approve(admin, accept(owner, link.token()));
		return new Venue(businessId, admin, owner);
	}

	public Venue venue(String slug) {
		return venue(slug, "professional");
	}

	public UUID branch(Venue venue, String name) {
		var result = api.post("/api/v1/businesses/" + venue.id() + "/branches",
				Map.of("name", name, "address", name + ", Cebu", "timeZone", "Asia/Manila"), venue.owner().session());
		assertThat(result).hasStatus(201);
		return UUID.fromString(api.body(result).get("id").asString());
	}

	public UUID roleId(Venue venue, String kind) {
		var roles = api.body(api.get("/api/v1/businesses/" + venue.id() + "/roles", venue.owner().session()));
		for (var role : roles) {
			if (role.get("kind").asString().equals(kind) && !role.get("editable").asBoolean() == kind.equals("owner")) {
				return UUID.fromString(role.get("id").asString());
			}
		}
		throw new AssertionError("No role " + kind);
	}

	public Link staffLink(Venue venue, String kind, java.util.List<UUID> branchIds) {
		var result = api.post("/api/v1/businesses/" + venue.id() + "/staff/invites",
				Map.of("inviteeName", "Staff", "roleId", roleId(venue, kind), "branchIds", branchIds),
				venue.owner().session());
		assertThat(result).hasStatus(201);
		return Link.of(api.body(result));
	}

	/** A staff member approved by the owner. */
	public Person staff(Venue venue, String email, String kind, java.util.List<UUID> branchIds) {
		Link link = staffLink(venue, kind, branchIds);
		Person person = person(email, "Staff " + email);
		approve(venue.owner(), accept(person, link.token()));
		return person;
	}

	/**
	 * A published venue with one branch (Asia/Manila) and "Court A": open 06:00 to midnight daily, PHP 450 an hour,
	 * PHP 600 on Friday 17:00 to 22:00, 30-minute steps, 1 to 4 hours, 15-minute holds and a 50% deposit.
	 */
	public ReadyVenue readyVenue(String slug) {
		return readyVenue(slug, "professional");
	}

	/** Like {@link #readyVenue(String)}, on another plan. */
	public ReadyVenue readyVenue(String slug, String planCode) {
		Venue venue = venue(slug, planCode);
		Cookie owner = venue.owner().session();
		String base = "/api/v1/businesses/" + venue.id();
		ok(api.patch(base, Map.of("name", "Venue " + slug, "type", "basketball", "contact",
				Map.of("phone", "0917 555 0100"), "paymentInstructions", Map.of("gcash", "0917 555 0100 (Venue)")),
				owner));
		UUID branchId = branch(venue, "Banilad");
		var hours = new java.util.ArrayList<Map<String, Object>>();
		for (int day = 1; day <= 7; day++) {
			hours.add(Map.of("weekday", day, "opens", "06:00", "closes", "24:00"));
		}
		ok(api.put(base + "/branches/" + branchId + "/hours",
				Map.of("effectiveFrom", "2027-01-01", "periods", hours), owner));
		UUID spaceId = id(ok(api.post(base + "/spaces", Map.of("branchId", branchId, "name", "Court A", "sport",
				"basketball", "capacity", 10, "baseHourly", 45000), owner)));
		ok(api.post(base + "/spaces/" + spaceId + "/pricing-rules", Map.of("name", "Friday peak", "priority", 10,
				"weekday", 5, "starts", "17:00", "ends", "22:00", "hourlyRate", 60000, "validFrom", "2027-01-01"), owner));
		ok(api.post(base + "/spaces/" + spaceId + "/policies", policy("2027-01-01"), owner));
		ok(api.post(base + "/spaces/" + spaceId + "/publish", Map.of("published", true), owner));
		var test = ok(api.post(base + "/setup/test-booking", Map.of("spaceId", spaceId), owner));
		if (!api.body(test).get("passed").asBoolean()) {
			throw new AssertionError("Setup test failed: " + api.body(test));
		}
		ok(api.post(base + "/publish", Map.of("published", true), owner));
		return new ReadyVenue(venue, branchId, spaceId, slug);
	}

	/** A guest quote for a local date and time, as the booking page would ask. */
	public org.springframework.test.web.servlet.assertj.MvcTestResult quote(UUID spaceId, String date, String start,
			int durationMin) {
		return api.post("/api/v1/quotes",
				Map.of("spaceId", spaceId, "date", date, "start", start, "durationMin", durationMin), null);
	}

	/** Sends a code to the email and types it in. Returns the verified check's id. */
	public UUID verifiedEmail(String slug, String email) {
		var started = ok(api.post("/api/v1/contact-checks",
				Map.of("slug", slug, "channel", "email", "destination", email), null));
		UUID checkId = UUID.fromString(api.body(started).get("id").asString());
		ok(api.post("/api/v1/contact-checks/" + checkId + "/verify", Map.of("code", codes.lastCode(email)), null));
		return checkId;
	}

	/** The hold request a guest's browser sends, with its own request key. */
	public org.springframework.test.web.servlet.assertj.MvcTestResult hold(UUID quoteId, UUID checkId, String name,
			String requestKey) {
		return api.post("/api/v1/holds",
				Map.of("quoteId", quoteId, "contactCheckId", checkId, "name", name, "acceptTerms", true), null,
				Map.of("Idempotency-Key", requestKey));
	}

	/** A guest books from the public page: verify email, quote, hold. Returns the hold response body. */
	public tools.jackson.databind.JsonNode guestHold(ReadyVenue venue, String date, String start, int durationMin,
			String email) {
		UUID checkId = verifiedEmail(venue.slug(), email);
		UUID quoteId = id(ok(quote(venue.spaceId(), date, start, durationMin)));
		return api.body(ok(hold(quoteId, checkId, "Guest " + email, UUID.randomUUID().toString())));
	}

	public static Map<String, Object> policy(String startDate) {
		return Map.ofEntries(Map.entry("startDate", startDate), Map.entry("intervalMin", 30),
				Map.entry("minDurationMin", 60), Map.entry("maxDurationMin", 240), Map.entry("noticeMin", 0),
				Map.entry("bufferMin", 0), Map.entry("holdMin", 15), Map.entry("graceMin", 15),
				Map.entry("depositBps", 5000), Map.entry("cancelMin", 1440),
				Map.entry("terms", Map.of("text", "Deposits are kept after a no-show.")));
	}

	private org.springframework.test.web.servlet.assertj.MvcTestResult ok(
			org.springframework.test.web.servlet.assertj.MvcTestResult result) {
		int status = result.getResponse().getStatus();
		if (status >= 300) {
			throw new AssertionError("Setup call failed with " + status + ": " + api.body(result));
		}
		return result;
	}

	public UUID id(org.springframework.test.web.servlet.assertj.MvcTestResult result) {
		return UUID.fromString(api.body(result).get("id").asString());
	}

	public record ReadyVenue(Venue venue, UUID branchId, UUID spaceId, String slug) {

		public UUID id() {
			return venue.id();
		}

		public Person owner() {
			return venue.owner();
		}

	}

	public record Person(UUID id, String email, Cookie session) {
	}

	public record Venue(UUID id, Person admin, Person owner) {
	}

	public record Link(UUID invitationId, String url, String token) {

		static Link of(tools.jackson.databind.JsonNode body) {
			String url = body.get("link").asString();
			return new Link(UUID.fromString(body.at("/invitation/id").asString()), url,
					url.substring(url.lastIndexOf('/') + 1));
		}

	}

}
