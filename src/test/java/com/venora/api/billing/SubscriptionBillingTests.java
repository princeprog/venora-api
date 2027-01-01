package com.venora.api.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import com.venora.api.billing.application.SubscriptionLifecycle;
import com.venora.api.messaging.application.NotificationSender;
import com.venora.api.platform.application.OutboxDispatcher;
import com.venora.api.support.Fixtures.Person;
import com.venora.api.support.Fixtures.Venue;
import com.venora.api.support.IntegrationTest;

import jakarta.servlet.http.Cookie;
import tools.jackson.databind.JsonNode;

/**
 * Subscription billing (guide p. 16-17, 31, 44-45): the owner pays Venora by manual transfer, the platform team
 * verifies it, and the subscription moves through trial, active, past due and expired on its dates.
 */
class SubscriptionBillingTests extends IntegrationTest {

	private static final byte[] PNG = { (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13 };

	@Autowired
	SubscriptionLifecycle lifecycle;

	@Autowired
	OutboxDispatcher dispatcher;

	@Autowired
	NotificationSender sender;

	@Test
	void theOwnerPaysAnInvoiceAndOneVerificationStartsThePaidTerm() {
		Venue venue = fixtures.venue("bill");
		Cookie owner = venue.owner().session();
		String base = "/api/v1/businesses/" + venue.id();

		JsonNode invoice = expect(api.post(base + "/invoices", Map.of(), owner), 200);
		assertThat(invoice.get("number").asString()).isEqualTo("VEN-000001");
		assertThat(invoice.get("kind").asString()).isEqualTo("first");
		assertThat(invoice.get("total").asLong()).isEqualTo(99900);
		assertThat(invoice.get("periodStart").asString()).isEqualTo("2027-03-15");
		assertThat(invoice.get("periodEnd").asString()).isEqualTo("2027-04-15");
		assertThat(invoice.get("lines").get(0).get("amount").asLong()).isEqualTo(99900);
		UUID invoiceId = UUID.fromString(invoice.get("id").asString());
		assertThat(expect(api.post(base + "/invoices", Map.of(), owner), 200).get("id").asString())
			.isEqualTo(invoiceId.toString());

		Person stranger = fixtures.person("stranger@example.com", "Stranger");
		assertThat(api.post(base + "/invoices", Map.of(), stranger.session())).hasStatus(403);
		assertThat(submit(invoiceId, stranger.session(), 99900, "GC-VEN-1", UUID.randomUUID().toString()))
			.hasStatus(403);

		String key = UUID.randomUUID().toString();
		JsonNode submitted = expect(submit(invoiceId, owner, 99900, "GC-VEN-1", key), 201);
		assertThat(submitted.get("state").asString()).isEqualTo("submitted");
		assertThat(expect(submit(invoiceId, owner, 99900, "GC-VEN-1", key), 201).get("id").asString())
			.isEqualTo(submitted.get("id").asString());
		assertThat(submit(invoiceId, owner, 100000, "GC-VEN-2", UUID.randomUUID().toString())).hasStatus(400);
		JsonNode listed = expect(api.get(base + "/invoices", owner), 200);
		assertThat(listed.get("instructions").asString()).contains("GCash");
		assertThat(listed.get("invoices").get(0).get("verified").asLong()).isZero();
		assertThat(listed.get("invoices").get(0).get("waiting").asLong()).isEqualTo(99900);
		assertThat(subscription(venue).get("state").asString()).isEqualTo("trialing");

		Venue other = fixtures.venue("other");
		JsonNode otherInvoice = expect(api.post("/api/v1/businesses/" + other.id() + "/invoices", Map.of(),
				other.owner().session()), 200);
		JsonNode reused = expect(submit(UUID.fromString(otherInvoice.get("id").asString()), other.owner().session(),
				99900, "gc-ven-1", UUID.randomUUID().toString()), 409);
		assertThat(reused.get("code").asString()).isEqualTo("duplicate_reference");

		Cookie admin = venue.admin().session();
		assertThat(api.get("/api/v1/admin/subscription-payments", owner)).hasStatus(403);
		JsonNode queue = expect(api.get("/api/v1/admin/subscription-payments", admin), 200);
		assertThat(queue).hasSize(1);
		assertThat(queue.get(0).get("businessName").asString()).isNotBlank();
		assertThat(queue.get(0).get("invoiceNumber").asString()).isEqualTo("VEN-000001");
		String proofId = queue.get(0).get("payment").get("proofIds").get(0).asString();
		assertThat(api.get("/api/v1/billing-proofs/" + proofId, owner)).hasStatus(200);
		assertThat(api.get("/api/v1/billing-proofs/" + proofId, admin)).hasStatus(200);
		assertThat(api.get("/api/v1/billing-proofs/" + proofId, other.owner().session())).hasStatus(403);

		String review = "/api/v1/admin/subscription-payments/" + submitted.get("id").asString() + "/review";
		assertThat(api.post(review, Map.of("decision", "approve"), owner)).hasStatus(403);
		JsonNode approved = expect(api.post(review, Map.of("decision", "approve"), admin), 200);
		assertThat(approved.get("receiptNo").asString()).isEqualTo("VR-000001");
		assertThat(approved.get("invoiceState").asString()).isEqualTo("paid");
		assertThat(approved.get("subscriptionState").asString()).isEqualTo("active");
		assertThat(approved.get("termEnd").asString()).isEqualTo("2027-04-15T00:00:00Z");
		assertThat(api.post(review, Map.of("decision", "approve"), admin)).hasStatus(409);

		JsonNode now = subscription(venue);
		assertThat(now.get("state").asString()).isEqualTo("active");
		assertThat(now.get("termStart").asString()).isEqualTo("2027-03-15T00:00:00Z");
		assertThat(expect(api.get(base + "/subscription/history", owner), 200).get(0).get("reason").asString())
			.isEqualTo("Invoice VEN-000001 paid");
		assertThat(jdbc.sql("select count(*) from billing.subscription_events where reason like 'Invoice%'")
			.query(Long.class).single()).isEqualTo(1);

		dispatcher.dispatchPending();
		sender.sendDue();
		var sent = jdbc.sql("select template from messaging.notifications where destination = :email order by template")
			.param("email", venue.owner().email()).query(String.class).list();
		assertThat(sent).containsExactly("billing.invoice_issued", "billing.payment_approved");
	}

	@Test
	void aRejectedReferenceCanBeCorrectedAndARenewalFollowsGraceThenExpiry() {
		Venue venue = fixtures.venue("renew");
		Cookie admin = venue.admin().session();
		UUID first = UUID.fromString(expect(api.post("/api/v1/businesses/" + venue.id() + "/invoices", Map.of(),
				venue.owner().session()), 200).get("id").asString());
		JsonNode wrong = expect(submit(first, venue.owner().session(), 99900, "GC-TYPO", UUID.randomUUID().toString()),
				201);
		String review = "/api/v1/admin/subscription-payments/" + wrong.get("id").asString() + "/review";
		assertThat(api.post(review, Map.of("decision", "reject"), admin)).hasStatus(400);
		assertThat(expect(api.post(review, Map.of("decision", "reject", "reason", "No such transfer"), admin), 200)
			.get("invoiceState").asString()).isEqualTo("open");
		pay(venue, first, "GC-TYPO");
		assertThat(subscription(venue).get("termEnd").asString()).isEqualTo("2027-04-15T00:00:00Z");

		clock.set(Instant.parse("2027-04-07T23:59:00Z"));
		lifecycle.run();
		assertThat(openInvoices()).isZero();
		clock.set(Instant.parse("2027-04-08T00:00:00Z"));
		lifecycle.run();
		lifecycle.run();
		assertThat(openInvoices()).isEqualTo(1);
		String renewal = jdbc.sql("select number || ' ' || kind || ' ' || period_start from billing.subscription_invoices where state = 'open'")
			.query(String.class)
			.single();
		assertThat(renewal).isEqualTo("VEN-000002 renewal 2027-04-15");

		clock.set(Instant.parse("2027-04-15T01:00:00Z"));
		lifecycle.run();
		Cookie owner = fixtures.signIn(venue.owner().email()).session();
		JsonNode pastDue = expect(api.get("/api/v1/businesses/" + venue.id() + "/subscription", owner), 200);
		assertThat(pastDue.get("state").asString()).isEqualTo("past_due");
		assertThat(pastDue.get("graceEnd").asString()).isEqualTo("2027-04-18T00:00:00Z");
		assertThat(pastDue.get("allowsNewWork").asBoolean()).isTrue();

		clock.set(Instant.parse("2027-04-18T00:00:00Z"));
		lifecycle.run();
		owner = fixtures.signIn(venue.owner().email()).session();
		JsonNode expired = expect(api.get("/api/v1/businesses/" + venue.id() + "/subscription", owner), 200);
		assertThat(expired.get("state").asString()).isEqualTo("expired");
		assertThat(expired.get("allowsNewWork").asBoolean()).isFalse();
		assertThat(api.body(api.post("/api/v1/businesses/" + venue.id() + "/branches",
				Map.of("name", "Talisay", "address", "Talisay, Cebu", "timeZone", "Asia/Manila"), owner)).get("code")
			.asString()).isEqualTo("subscription_inactive");
		assertThat(api.get("/api/v1/businesses/" + venue.id() + "/reports/collections?from=2027-04-01&to=2027-04-30",
				owner)).hasStatus(200);

		UUID renewalId = jdbc.sql("select id from billing.subscription_invoices where state = 'open'")
			.query(UUID.class).single();
		pay(venue, renewalId, "GC-RENEW");
		JsonNode renewed = subscription(venue);
		assertThat(renewed.get("state").asString()).isEqualTo("active");
		assertThat(renewed.get("termStart").asString()).isEqualTo("2027-04-18T00:00:00Z");
		assertThat(renewed.get("termEnd").asString()).isEqualTo("2027-05-18T00:00:00Z");
		var topics = jdbc.sql("select topic from platform.outbox_events where topic like 'billing.%' order by created_at")
			.query(String.class).list();
		assertThat(topics).contains("billing.payment_rejected", "billing.past_due", "billing.expired");
	}

	@Test
	void anUnpaidTrialExpiresButTheOwnerCanStillRenew() {
		Venue venue = fixtures.venue("trial");
		clock.set(Instant.parse("2027-03-08T00:00:00Z"));
		lifecycle.run();
		assertThat(openInvoices()).isEqualTo(1);
		clock.set(Instant.parse("2027-03-15T00:00:00Z"));
		lifecycle.run();
		assertThat(subscription(venue).get("state").asString()).isEqualTo("expired");
		Cookie owner = fixtures.signIn(venue.owner().email()).session();
		JsonNode invoice = expect(api.post("/api/v1/businesses/" + venue.id() + "/invoices", Map.of(), owner), 200);
		assertThat(invoice.get("number").asString()).isEqualTo("VEN-000001");
		pay(venue, UUID.fromString(invoice.get("id").asString()), "GC-LATE");
		assertThat(subscription(venue).get("termEnd").asString()).isEqualTo("2027-04-15T00:00:00Z");
	}

	@Test
	void cancelResumePlanChangeAndSuspensionAreRecorded() {
		Venue venue = fixtures.venue("plan");
		Cookie owner = venue.owner().session();
		Cookie admin = venue.admin().session();
		String base = "/api/v1/businesses/" + venue.id();
		pay(venue, UUID.fromString(expect(api.post(base + "/invoices", Map.of(), owner), 200).get("id").asString()),
				"GC-PLAN");

		JsonNode canceled = expect(api.post(base + "/subscription/cancel", Map.of("reason", "Closing for summer"),
				owner), 200);
		assertThat(canceled.get("state").asString()).isEqualTo("canceled");
		assertThat(canceled.get("cancelAt").asString()).isEqualTo("2027-04-15T00:00:00Z");
		assertThat(canceled.get("allowsNewWork").asBoolean()).isTrue();
		JsonNode resumed = expect(api.post(base + "/subscription/resume", Map.of(), owner), 200);
		assertThat(resumed.get("state").asString()).isEqualTo("active");
		assertThat(resumed.get("cancelAt").isNull()).isTrue();

		JsonNode open = expect(api.post(base + "/invoices", Map.of(), owner), 200);
		assertThat(open.get("total").asLong()).isEqualTo(99900);
		JsonNode changed = expect(api.put(base + "/subscription/plan", Map.of("planCode", "starter"), owner), 200);
		assertThat(changed.get("planCode").asString()).isEqualTo("starter");
		JsonNode reissued = expect(api.post(base + "/invoices", Map.of(), owner), 200);
		assertThat(reissued.get("total").asLong()).isEqualTo(49900);
		assertThat(reissued.get("periodStart").asString()).isEqualTo(open.get("periodStart").asString());
		assertThat(jdbc.sql("select void_reason from billing.subscription_invoices where id = :id")
			.param("id", UUID.fromString(open.get("id").asString())).query(String.class).single())
			.isEqualTo("Plan changed to Starter");

		String suspend = "/api/v1/admin/businesses/" + venue.id() + "/subscription/suspend";
		assertThat(api.post(suspend, Map.of("reason", "Chargeback"), owner)).hasStatus(403);
		assertThat(api.post(suspend, Map.of(), admin)).hasStatus(400);
		JsonNode suspended = expect(api.post(suspend, Map.of("reason", "Disputed transfer"), admin), 200);
		assertThat(suspended.get("state").asString()).isEqualTo("suspended");
		assertThat(suspended.get("allowsNewWork").asBoolean()).isFalse();
		assertThat(api.body(api.post(base + "/branches",
				Map.of("name", "Talisay", "address", "Talisay, Cebu", "timeZone", "Asia/Manila"), owner)).get("code")
			.asString()).isEqualTo("subscription_inactive");
		JsonNode lifted = expect(api.post("/api/v1/admin/businesses/" + venue.id() + "/subscription/unsuspend",
				Map.of("reason", "Transfer confirmed"), admin), 200);
		assertThat(lifted.get("state").asString()).isEqualTo("active");
		assertThat(jdbc.sql("select count(*) from platform.activity_logs where action like 'subscription.%'")
			.query(Long.class).single()).isEqualTo(5);
	}

	/** Submits the full amount and has the platform team approve it, signing both in again after clock jumps. */
	private void pay(Venue venue, UUID invoiceId, String reference) {
		Cookie owner = fixtures.signIn(venue.owner().email()).session();
		JsonNode submitted = expect(submit(invoiceId, owner, 0, reference, null), 201);
		expect(api.post("/api/v1/admin/subscription-payments/" + submitted.get("id").asString() + "/review",
				Map.of("decision", "approve"), fixtures.signIn("admin@venora.test").session()), 200);
	}

	private MvcTestResult submit(UUID invoiceId, Cookie session, long amount, String reference, String key) {
		long value = amount;
		if (value == 0) {
			value = jdbc.sql("select total from billing.subscription_invoices where id = :id").param("id", invoiceId)
				.query(Long.class).single();
		}
		return mvc.post()
			.uri("/api/v1/invoices/" + invoiceId + "/payments")
			.multipart()
			.file(new MockMultipartFile("file", "transfer.png", "image/png", PNG))
			.param("method", "gcash")
			.param("amount", String.valueOf(value))
			.param("reference", reference)
			.header("Idempotency-Key", key == null ? UUID.randomUUID().toString() : key)
			.cookie(session)
			.with(csrf())
			.exchange();
	}

	private JsonNode subscription(Venue venue) {
		return expect(api.get("/api/v1/admin/businesses/" + venue.id() + "/subscription",
				fixtures.signIn("admin@venora.test").session()), 200);
	}

	private long openInvoices() {
		return jdbc.sql("select count(*) from billing.subscription_invoices where state = 'open'").query(Long.class)
			.single();
	}

	private JsonNode expect(MvcTestResult result, int status) {
		int actual = result.getResponse().getStatus();
		if (actual != status) {
			throw new AssertionError("Expected " + status + " but got " + actual + ": " + api.body(result));
		}
		return api.body(result);
	}

}
