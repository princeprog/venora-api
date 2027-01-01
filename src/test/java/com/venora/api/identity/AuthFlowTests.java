package com.venora.api.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import com.venora.api.support.Fixtures;
import com.venora.api.support.IntegrationTest;
import com.venora.api.support.TestApi;

import jakarta.servlet.http.Cookie;

class AuthFlowTests extends IntegrationTest {

	@Test
	void registersAndSignsIn() {
		var ana = fixtures.person("ana@example.com", "Ana Cruz");

		var me = api.get("/api/v1/me", ana.session());

		assertThat(me).hasStatusOk();
		assertThat(api.body(me).get("email").asString()).isEqualTo("ana@example.com");
		assertThat(api.body(me).get("platformAdmin").asBoolean()).isFalse();
	}

	@Test
	void keepsTheSessionCookieOutOfScripts() {
		var result = api.post("/api/v1/auth/register",
				Map.of("email", "ana@example.com", "name", "Ana", "password", Fixtures.PASSWORD), null);

		String header = result.getResponse().getHeader("Set-Cookie");
		assertThat(header).contains("HttpOnly").contains("SameSite=Lax").contains("Path=/");
		assertThat(jdbc.sql("select token_digest from identity.sessions").query(String.class).single())
			.doesNotContain(TestApi.sessionCookie(result).getValue())
			.hasSize(64);
	}

	@Test
	void treatsEmailsAsCaseInsensitive() {
		fixtures.person("ana@example.com", "Ana");

		var again = api.post("/api/v1/auth/register",
				Map.of("email", "ANA@example.com", "name", "Ana", "password", Fixtures.PASSWORD), null);

		assertThat(again).hasStatus(409);
		assertThat(api.body(again).get("code").asString()).isEqualTo("email_taken");
	}

	@Test
	void rejectsWeakPasswordsAsFieldErrors() {
		var result = api.post("/api/v1/auth/register",
				Map.of("email", "ana@example.com", "name", "Ana", "password", "short"), null);

		assertThat(result).hasStatus(400);
		assertThat(api.body(result).at("/errors/password").asString()).contains("at least 10");
	}

	@Test
	void rejectsWrongPasswordWithoutSayingWhichPartWasWrong() {
		fixtures.person("ana@example.com", "Ana");

		var wrong = api.post("/api/v1/auth/login", Map.of("email", "ana@example.com", "password", "not-the-password"),
				null);
		var unknown = api.post("/api/v1/auth/login", Map.of("email", "nobody@example.com", "password", "whatever-123"),
				null);

		assertThat(wrong).hasStatus(401);
		assertThat(unknown).hasStatus(401);
		assertThat(api.body(wrong).get("detail")).isEqualTo(api.body(unknown).get("detail"));
	}

	@Test
	void blocksGuessingAfterFiveFailures() {
		fixtures.person("ana@example.com", "Ana");
		for (int i = 0; i < 5; i++) {
			api.post("/api/v1/auth/login", Map.of("email", "ana@example.com", "password", "wrong-password-" + i), null);
		}

		var blocked = api.post("/api/v1/auth/login", Map.of("email", "ana@example.com", "password", Fixtures.PASSWORD),
				null);
		assertThat(blocked).hasStatus(429);

		clock.advance(Duration.ofMinutes(16));
		assertThat(api.post("/api/v1/auth/login", Map.of("email", "ana@example.com", "password", Fixtures.PASSWORD), null))
			.hasStatusOk();
	}

	@Test
	void requiresSignInForPrivateRoutes() {
		var result = api.get("/api/v1/me", null);

		assertThat(result).hasStatus(401);
		assertThat(api.body(result).get("code").asString()).isEqualTo("unauthenticated");
	}

	@Test
	void rejectsChangesWithoutTheCsrfToken() {
		var ana = fixtures.person("ana@example.com", "Ana");

		var result = mvc.post()
			.uri("/api/v1/auth/logout")
			.cookie(ana.session())
			.contentType(MediaType.APPLICATION_JSON)
			.exchange();

		assertThat(result).hasStatus(403);
		assertThat(api.body(result).get("code").asString()).isEqualTo("csrf_invalid");
	}

	@Test
	void keepsTheCsrfTokenDuringASessionAndReplacesItOnSignIn() {
		var ana = fixtures.person("ana@example.com", "Ana");

		var me = mvc.get().uri("/api/v1/me").cookie(ana.session(), new Cookie("XSRF-TOKEN", "token-from-before")).exchange();
		assertThat(me).hasStatusOk();
		assertThat(me.getResponse().getCookie("XSRF-TOKEN")).as("a signed-in request keeps the token").isNull();

		var login = api.post("/api/v1/auth/login", Map.of("email", "ana@example.com", "password", Fixtures.PASSWORD),
				null);
		assertThat(login).hasStatusOk();
		Cookie dropped = login.getResponse().getCookie("XSRF-TOKEN");
		assertThat(dropped).as("signing in drops the token used before").isNotNull();
		assertThat(dropped.getMaxAge()).isZero();
	}

	@Test
	void signingOutEndsTheSession() {
		var ana = fixtures.person("ana@example.com", "Ana");

		assertThat(api.post("/api/v1/auth/logout", null, ana.session())).hasStatus(204);

		assertThat(api.get("/api/v1/me", ana.session())).hasStatus(401);
	}

	@Test
	void expiresIdleSessions() {
		var ana = fixtures.person("ana@example.com", "Ana");

		clock.advance(Duration.ofHours(13));

		assertThat(api.get("/api/v1/me", ana.session())).hasStatus(401);
	}

	@Test
	void changingThePasswordSignsOutOtherBrowsers() {
		var phone = fixtures.person("ana@example.com", "Ana");
		var laptop = fixtures.signIn("ana@example.com");

		var change = api.post("/api/v1/me/password",
				Map.of("currentPassword", Fixtures.PASSWORD, "newPassword", "a-brand-new-password"), laptop.session());

		assertThat(change).hasStatus(204);
		assertThat(api.get("/api/v1/me", laptop.session())).hasStatusOk();
		assertThat(api.get("/api/v1/me", phone.session())).hasStatus(401);
	}

	@Test
	void keepsAdminRoutesForThePlatformTeam() {
		var ana = fixtures.person("ana@example.com", "Ana");

		assertThat(api.get("/api/v1/admin/users?query=ana", ana.session())).hasStatus(403);
	}

	@Test
	void recoversAnAccountWithAnAdminIssuedLink() {
		var ana = fixtures.person("ana@example.com", "Ana");
		var admin = fixtures.platformAdmin();

		var issued = api.post("/api/v1/admin/users/" + ana.id() + "/password-resets",
				Map.of("reason", "Confirmed by phone call"), admin.session());
		assertThat(issued).hasStatus(201);
		String link = api.body(issued).get("link").asString();
		String token = link.substring(link.lastIndexOf('/') + 1);

		assertThat(api.get("/api/v1/auth/password-resets/" + token, null)).hasStatusOk();
		var reset = api.post("/api/v1/auth/password-resets/" + token, Map.of("password", "recovered-password-1"), null);

		assertThat(reset).hasStatusOk();
		assertThat(api.get("/api/v1/me", ana.session())).hasStatus(401);
		assertThat(api.get("/api/v1/me", TestApi.sessionCookie(reset))).hasStatusOk();
		assertThat(api.post("/api/v1/auth/password-resets/" + token, Map.of("password", "another-password-2"), null))
			.hasStatus(422);
		assertThat(jdbc.sql("select count(*) from platform.activity_logs where action like 'password_reset.%'")
			.query(Long.class)
			.single()).isEqualTo(2);
	}

	@Test
	void aNewResetLinkReplacesTheOldOne() {
		var ana = fixtures.person("ana@example.com", "Ana");
		var admin = fixtures.platformAdmin();
		String uri = "/api/v1/admin/users/" + ana.id() + "/password-resets";
		String first = api.body(api.post(uri, Map.of("reason", "Call"), admin.session())).get("link").asString();
		api.post(uri, Map.of("reason", "Second call"), admin.session());

		String token = first.substring(first.lastIndexOf('/') + 1);
		assertThat(api.get("/api/v1/auth/password-resets/" + token, null)).hasStatus(422);
	}

	@Test
	void ignoresAForgedCookie() {
		var result = api.get("/api/v1/me", new Cookie("venora_session", "forged"));

		assertThat(result).hasStatus(401);
	}

}
