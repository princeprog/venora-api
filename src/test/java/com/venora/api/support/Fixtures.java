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

	private TestApi api;

	Fixtures(AccountService accounts) {
		this.accounts = accounts;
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
