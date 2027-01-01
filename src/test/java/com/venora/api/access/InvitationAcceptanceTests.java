package com.venora.api.access;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.Test;

import com.venora.api.support.IntegrationTest;

/** The guide's invitation acceptance tests (p. 24-25), with the copied-link-plus-approval decision. */
class InvitationAcceptanceTests extends IntegrationTest {

	// ----- Invitation boundary

	@Test
	void aDemoRequestCreatesNoBusinessOrAccess() {
		var submitted = api.post("/api/v1/demo-requests", Map.of("venueName", "Banilad Courts", "contactName", "Ana",
				"email", "ana@example.com"), null);

		assertThat(submitted).hasStatus(201);
		assertThat(count("business.businesses")).isZero();
		assertThat(count("access.business_members")).isZero();
		var ana = fixtures.person("ana@example.com", "Ana");
		assertThat(api.body(api.get("/api/v1/me/memberships", ana.session()))).isEmpty();
	}

	@Test
	void aNewBusinessStaysPendingWithoutOwnerAccess() {
		var admin = fixtures.platformAdmin();
		UUID businessId = fixtures.pendingBusiness(admin, "banilad", "starter");

		var business = api.body(api.get("/api/v1/admin/businesses/" + businessId, admin.session()));

		assertThat(business.get("state").asString()).isEqualTo("pending");
		assertThat(business.get("activatedAt").isNull()).isTrue();
		assertThat(count("billing.subscriptions")).isZero();
	}

	@Test
	void openingOrAcceptingTheLinkGrantsNothingUntilApproval() {
		var admin = fixtures.platformAdmin();
		UUID businessId = fixtures.pendingBusiness(admin, "banilad", "starter");
		var link = fixtures.ownerLink(admin, businessId);
		var owner = fixtures.person("owner@banilad.test", "Owner");

		assertThat(api.get("/api/v1/invitations/preview?token=" + link.token(), null)).hasStatusOk();
		var accepted = api.post("/api/v1/invitations/accept", Map.of("token", link.token()), owner.session());

		assertThat(api.body(accepted).get("status").asString()).isEqualTo("awaiting_approval");
		assertThat(api.body(api.get("/api/v1/me/memberships", owner.session()))).isEmpty();
		assertThat(api.get("/api/v1/businesses/" + businessId, owner.session())).hasStatus(403);
	}

	@Test
	void approvingTheFirstOwnerActivatesTheBusinessAndStartsTheTrialOnce() {
		clock.set(java.time.Instant.parse("2027-03-01T02:00:00Z"));
		var venue = fixtures.venue("banilad", "starter");

		var subscription = api.body(api.get("/api/v1/businesses/" + venue.id() + "/subscription", venue.owner().session()));
		assertThat(subscription.get("state").asString()).isEqualTo("trialing");
		assertThat(subscription.get("trialEnd").asString()).isEqualTo("2027-03-15T02:00:00Z");
		var memberships = api.body(api.get("/api/v1/me/memberships", venue.owner().session()));
		assertThat(memberships).hasSize(1);
		assertThat(memberships.get(0).get("roleKind").asString()).isEqualTo("owner");
		assertThat(memberships.get(0).get("businessState").asString()).isEqualTo("active");
	}

	@Test
	void anOwnerGrantsStaffAccessOnlyAtTheirOwnBusiness() {
		var banilad = fixtures.venue("banilad");
		var talisay = fixtures.venue("talisay");
		UUID talisayBranch = fixtures.branch(talisay, "Talisay");

		var result = api.post("/api/v1/businesses/" + talisay.id() + "/staff/invites",
				Map.of("inviteeName", "Rico", "roleId", fixtures.roleId(talisay, "receptionist"), "branchIds",
						List.of(talisayBranch)),
				banilad.owner().session());

		assertThat(result).hasStatus(403);
	}

	@Test
	void staffCannotInviteStaff() {
		var venue = fixtures.venue("banilad");
		UUID branch = fixtures.branch(venue, "Banilad");
		var manager = fixtures.staff(venue, "mara@example.com", "manager", List.of(branch));

		var result = api.post("/api/v1/businesses/" + venue.id() + "/staff/invites", Map.of("inviteeName", "Rico",
				"roleId", fixtures.roleId(venue, "receptionist"), "branchIds", List.of(branch)), manager.session());

		assertThat(result).hasStatus(403);
	}

	// ----- Invitation race

	@Test
	void theSameLinkAcceptedInTwoTabsGivesOneRequest() {
		var admin = fixtures.platformAdmin();
		UUID businessId = fixtures.pendingBusiness(admin, "banilad", "starter");
		var link = fixtures.ownerLink(admin, businessId);
		var owner = fixtures.person("owner@banilad.test", "Owner");

		UUID first = fixtures.accept(owner, link.token());
		UUID second = fixtures.accept(owner, link.token());

		assertThat(first).isEqualTo(second);
		assertThat(jdbc.sql("select count(*) from access.invitation_events where action = 'claimed'")
			.query(Long.class)
			.single()).isEqualTo(1);
	}

	@Test
	void approvingTwiceAtOnceGivesOneMembershipAndOneTrial() throws Exception {
		var admin = fixtures.platformAdmin();
		UUID businessId = fixtures.pendingBusiness(admin, "banilad", "starter");
		var link = fixtures.ownerLink(admin, businessId);
		var owner = fixtures.person("owner@banilad.test", "Owner");
		UUID invitationId = fixtures.accept(owner, link.token());

		Callable<Integer> approve = () -> api.post("/api/v1/invitations/" + invitationId + "/approve", null,
				admin.session()).getResponse().getStatus();
		try (var pool = Executors.newFixedThreadPool(2)) {
			var a = pool.submit(approve);
			var b = pool.submit(approve);
			assertThat(List.of(a.get(), b.get())).containsOnly(200);
		}

		assertThat(count("access.business_members")).isEqualTo(1);
		assertThat(count("billing.subscriptions")).isEqualTo(1);
		assertThat(jdbc.sql("select count(*) from billing.subscription_events").query(Long.class).single()).isEqualTo(1);
	}

	@Test
	void expiredRevokedAndReplacedLinksGrantNothing() {
		var venue = fixtures.venue("banilad");
		UUID branch = fixtures.branch(venue, "Banilad");
		var expired = fixtures.staffLink(venue, "receptionist", List.of(branch));
		var revoked = fixtures.staffLink(venue, "receptionist", List.of(branch));
		var replaced = fixtures.staffLink(venue, "receptionist", List.of(branch));
		assertThat(api.post("/api/v1/invitations/" + revoked.invitationId() + "/revoke", Map.of("reason", "Wrong person"),
				venue.owner().session()))
			.hasStatusOk();
		var renewed = api.post("/api/v1/invitations/" + replaced.invitationId() + "/resend", null, venue.owner().session());
		assertThat(renewed).hasStatusOk();
		clock.advance(Duration.ofHours(24));
		var rico = fixtures.person("rico@example.com", "Rico");

		assertThat(codeOf(api.post("/api/v1/invitations/accept", Map.of("token", expired.token()), rico.session())))
			.isEqualTo("invite_expired");
		assertThat(codeOf(api.post("/api/v1/invitations/accept", Map.of("token", revoked.token()), rico.session())))
			.isEqualTo("invite_revoked");
		assertThat(codeOf(api.post("/api/v1/invitations/accept", Map.of("token", replaced.token()), rico.session())))
			.isEqualTo("invite_revoked");
		assertThat(api.body(api.get("/api/v1/me/memberships", rico.session()))).isEmpty();
	}

	@Test
	void aClaimedRequestDoesNotExpireWithTheLink() {
		var venue = fixtures.venue("banilad");
		UUID branch = fixtures.branch(venue, "Banilad");
		var link = fixtures.staffLink(venue, "receptionist", List.of(branch));
		var rico = fixtures.person("rico@example.com", "Rico");
		UUID invitationId = fixtures.accept(rico, link.token());

		clock.advance(Duration.ofDays(3));
		fixtures.approve(fixtures.signIn(venue.owner().email()), invitationId);

		assertThat(api.body(api.get("/api/v1/me/memberships", fixtures.signIn("rico@example.com").session()))).hasSize(1);
	}

	// ----- Invitation approval

	@Test
	void whenTwoPeopleOpenTheSameLinkOnlyTheFirstCanClaimIt() {
		var venue = fixtures.venue("banilad");
		UUID branch = fixtures.branch(venue, "Banilad");
		var link = fixtures.staffLink(venue, "receptionist", List.of(branch));
		var rico = fixtures.person("rico@example.com", "Rico");
		var mallory = fixtures.person("mallory@example.com", "Mallory");

		fixtures.accept(rico, link.token());
		var second = api.post("/api/v1/invitations/accept", Map.of("token", link.token()), mallory.session());

		assertThat(second).hasStatus(409);
		assertThat(codeOf(second)).isEqualTo("invite_claimed");
	}

	@Test
	void theInviterSeesWhoClaimedTheLinkBeforeApproving() {
		var venue = fixtures.venue("banilad");
		UUID branch = fixtures.branch(venue, "Banilad");
		var link = fixtures.staffLink(venue, "receptionist", List.of(branch));
		fixtures.accept(fixtures.person("rico@example.com", "Rico Santos"), link.token());

		var invites = api.body(api.get("/api/v1/businesses/" + venue.id() + "/staff/invites", venue.owner().session()));

		assertThat(invites.get(0).get("status").asString()).isEqualTo("awaiting_approval");
		assertThat(invites.get(0).at("/claimedBy/name").asString()).isEqualTo("Rico Santos");
		assertThat(invites.get(0).at("/claimedBy/email").asString()).isEqualTo("rico@example.com");
	}

	@Test
	void aRejectedPersonGetsNoAccess() {
		var venue = fixtures.venue("banilad");
		UUID branch = fixtures.branch(venue, "Banilad");
		var link = fixtures.staffLink(venue, "receptionist", List.of(branch));
		var mallory = fixtures.person("mallory@example.com", "Mallory");
		UUID invitationId = fixtures.accept(mallory, link.token());

		var rejected = api.post("/api/v1/invitations/" + invitationId + "/reject",
				Map.of("reason", "Not the person I invited"), venue.owner().session());

		assertThat(api.body(rejected).get("status").asString()).isEqualTo("revoked");
		assertThat(api.post("/api/v1/invitations/" + invitationId + "/approve", null, venue.owner().session()))
			.hasStatus(409);
		assertThat(api.body(api.get("/api/v1/me/memberships", mallory.session()))).isEmpty();
		assertThat(jdbc.sql("select reason from access.invitation_events where action = 'rejected'")
			.query(String.class)
			.single()).isEqualTo("Not the person I invited");
	}

	@Test
	void approvalFailsSafelyWhenTheLastSeatWasTaken() {
		var venue = fixtures.venue("banilad", "starter");
		UUID branch = fixtures.branch(venue, "Banilad");
		var first = fixtures.staffLink(venue, "receptionist", List.of(branch));
		var second = fixtures.staffLink(venue, "receptionist", List.of(branch));
		var third = fixtures.staffLink(venue, "receptionist", List.of(branch));
		UUID a = fixtures.accept(fixtures.person("a@example.com", "A"), first.token());
		UUID b = fixtures.accept(fixtures.person("b@example.com", "B"), second.token());
		var carla = fixtures.person("c@example.com", "C");
		UUID c = fixtures.accept(carla, third.token());
		fixtures.approve(venue.owner(), a);
		fixtures.approve(venue.owner(), b);

		var result = api.post("/api/v1/invitations/" + c + "/approve", null, venue.owner().session());

		assertThat(result).hasStatus(409);
		assertThat(codeOf(result)).isEqualTo("no_seat");
		assertThat(jdbc.sql("select status from access.invitations where id = ?").param(c).query(String.class).single())
			.isEqualTo("awaiting_approval");
		assertThat(api.body(api.get("/api/v1/me/memberships", carla.session()))).isEmpty();
	}

	@Test
	void aNewOwnerLinkCannotOpenWhileOneIsOpen() {
		var admin = fixtures.platformAdmin();
		UUID businessId = fixtures.pendingBusiness(admin, "banilad", "starter");
		fixtures.ownerLink(admin, businessId);

		var again = api.post("/api/v1/admin/businesses/" + businessId + "/invites", Map.of("inviteeName", "Owner"),
				admin.session());

		assertThat(codeOf(again)).isEqualTo("invite_open");
	}

	@Test
	void ownershipTransfersOnApprovalWithoutANewTrial() {
		var venue = fixtures.venue("banilad");
		var transfer = api.post("/api/v1/admin/businesses/" + venue.id() + "/ownership-transfers",
				Map.of("inviteeName", "New owner", "reason", "Sale confirmed with documents"), venue.admin().session());
		assertThat(transfer).hasStatus(201);
		String url = api.body(transfer).get("link").asString();
		var successor = fixtures.person("new@example.com", "New owner");
		UUID invitationId = fixtures.accept(successor, url.substring(url.lastIndexOf('/') + 1));

		assertThat(api.body(api.get("/api/v1/me/memberships", venue.owner().session()))).hasSize(1);
		fixtures.approve(venue.admin(), invitationId);

		assertThat(api.body(api.get("/api/v1/me/memberships", venue.owner().session()))).isEmpty();
		assertThat(api.body(api.get("/api/v1/me/memberships", successor.session())).get(0).get("roleKind").asString())
			.isEqualTo("owner");
		assertThat(count("billing.subscriptions")).isEqualTo(1);
		assertThat(jdbc.sql("select outcome from access.ownership_transfers").query(String.class).single())
			.isEqualTo("completed");
	}

	@Test
	void linksAreStoredOnlyAsDigests() {
		var admin = fixtures.platformAdmin();
		UUID businessId = fixtures.pendingBusiness(admin, "banilad", "starter");
		var link = fixtures.ownerLink(admin, businessId);

		String stored = jdbc.sql("select token_digest from access.invitations").query(String.class).single();

		assertThat(stored).isNotEqualTo(link.token()).hasSize(64);
	}

	private long count(String table) {
		return jdbc.sql("select count(*) from " + table).query(Long.class).single();
	}

	private String codeOf(org.springframework.test.web.servlet.assertj.MvcTestResult result) {
		return api.body(result).get("code").asString();
	}

}
