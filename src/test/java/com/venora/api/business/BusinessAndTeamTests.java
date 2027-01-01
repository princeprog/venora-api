package com.venora.api.business;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.venora.api.support.IntegrationTest;

class BusinessAndTeamTests extends IntegrationTest {

	@Test
	void onlyThePlatformTeamCreatesBusinesses() {
		var ana = fixtures.person("ana@example.com", "Ana");

		var result = api.post("/api/v1/admin/businesses", Map.of("name", "Mine", "slug", "mine", "type", "badminton",
				"ownerName", "Ana", "ownerEmail", "ana@example.com", "planCode", "starter"), ana.session());

		assertThat(result).hasStatus(403);
	}

	@Test
	void thePlatformTeamListsAndSearchesBusinesses() {
		var admin = fixtures.platformAdmin();
		fixtures.pendingBusiness(admin, "banilad", "starter");
		fixtures.pendingBusiness(admin, "talisay", "professional");

		var all = api.get("/api/v1/admin/businesses", admin.session());
		var found = api.get("/api/v1/admin/businesses?query=TALI", admin.session());

		assertThat(all).hasStatus(200);
		assertThat(api.body(all).valueStream().map(b -> b.get("slug").asString())).containsExactly("talisay", "banilad");
		assertThat(api.body(found).valueStream().map(b -> b.get("slug").asString())).containsExactly("talisay");
	}

	@Test
	void rejectsADuplicateBookingPageAddress() {
		var admin = fixtures.platformAdmin();
		fixtures.pendingBusiness(admin, "banilad", "starter");

		var again = api.post("/api/v1/admin/businesses", Map.of("name", "Other", "slug", "banilad", "type", "badminton",
				"ownerName", "X", "ownerEmail", "x@example.com", "planCode", "starter"), admin.session());

		assertThat(again).hasStatus(409);
		assertThat(api.body(again).get("code").asString()).isEqualTo("slug_taken");
	}

	@Test
	void convertsADemoRequestOnce() {
		var admin = fixtures.platformAdmin();
		var lead = api.body(api.post("/api/v1/demo-requests",
				Map.of("venueName", "Banilad", "contactName", "Ana", "email", "ana@example.com"), null));
		String leadId = lead.get("id").asString();

		var created = api.post("/api/v1/admin/businesses", Map.of("name", "Banilad", "slug", "banilad", "type",
				"badminton", "ownerName", "Ana", "ownerEmail", "ana@example.com", "planCode", "starter", "demoRequestId",
				leadId), admin.session());
		var twice = api.post("/api/v1/admin/businesses", Map.of("name", "Banilad 2", "slug", "banilad-2", "type",
				"badminton", "ownerName", "Ana", "ownerEmail", "ana@example.com", "planCode", "starter", "demoRequestId",
				leadId), admin.session());

		assertThat(created).hasStatus(201);
		assertThat(twice).hasStatus(409);
		var leads = api.body(api.get("/api/v1/admin/demo-requests?includeClosed=true", admin.session()));
		assertThat(leads.get(0).get("status").asString()).isEqualTo("converted");
	}

	@Test
	void aDeclinedDemoRequestKeepsItsReason() {
		var admin = fixtures.platformAdmin();
		String leadId = api.body(api.post("/api/v1/demo-requests",
				Map.of("venueName", "Banilad", "contactName", "Ana", "email", "ana@example.com"), null))
			.get("id")
			.asString();

		var declined = api.post("/api/v1/admin/demo-requests/" + leadId + "/decline",
				Map.of("reason", "Outside the pilot area"), admin.session());

		assertThat(api.body(declined).get("status").asString()).isEqualTo("declined");
		assertThat(api.body(declined).get("declineReason").asString()).isEqualTo("Outside the pilot area");
		assertThat(jdbc.sql("select count(*) from business.businesses").query(Long.class).single()).isZero();
	}

	@Test
	void limitsBranchesByPlan() {
		var venue = fixtures.venue("banilad", "starter");
		fixtures.branch(venue, "Banilad");

		var second = api.post("/api/v1/businesses/" + venue.id() + "/branches",
				Map.of("name", "Talisay", "address", "Talisay", "timeZone", "Asia/Manila"), venue.owner().session());

		assertThat(second).hasStatus(409);
		assertThat(api.body(second).get("code").asString()).isEqualTo("plan_limit");
	}

	@Test
	void rejectsUnknownTimeZones() {
		var venue = fixtures.venue("banilad");

		var result = api.post("/api/v1/businesses/" + venue.id() + "/branches",
				Map.of("name", "Banilad", "address", "Cebu", "timeZone", "Mars/Olympus"), venue.owner().session());

		assertThat(result).hasStatus(400);
		assertThat(api.body(result).at("/errors/timeZone").asString()).contains("Asia/Manila");
	}

	@Test
	void staffSeeOnlyTheirAssignedBranches() {
		var venue = fixtures.venue("banilad");
		UUID banilad = fixtures.branch(venue, "Banilad");
		fixtures.branch(venue, "Talisay");
		var receptionist = fixtures.staff(venue, "rico@example.com", "receptionist", List.of(banilad));

		var branches = api.body(api.get("/api/v1/businesses/" + venue.id() + "/branches", receptionist.session()));
		var membership = api.body(api.get("/api/v1/me/memberships", receptionist.session())).get(0);

		assertThat(branches).hasSize(1);
		assertThat(branches.get(0).get("name").asString()).isEqualTo("Banilad");
		assertThat(membership.get("allBranches").asBoolean()).isFalse();
		assertThat(membership.get("permissions").toString()).contains("payments.verify").doesNotContain("reports.view");
	}

	@Test
	void staffNeedABranch() {
		var venue = fixtures.venue("banilad");

		var result = api.post("/api/v1/businesses/" + venue.id() + "/staff/invites", Map.of("inviteeName", "Rico",
				"roleId", fixtures.roleId(venue, "receptionist"), "branchIds", List.of()), venue.owner().session());

		assertThat(result).hasStatus(400);
	}

	@Test
	void deactivatingAMemberEndsTheirAccessHereOnly() {
		var banilad = fixtures.venue("banilad");
		var talisay = fixtures.venue("talisay");
		UUID b1 = fixtures.branch(banilad, "Banilad");
		UUID b2 = fixtures.branch(talisay, "Talisay");
		var rico = fixtures.staff(banilad, "rico@example.com", "receptionist", List.of(b1));
		var ricoAtTalisay = api.post("/api/v1/invitations/accept",
				Map.of("token", fixtures.staffLink(talisay, "receptionist", List.of(b2)).token()), rico.session());
		fixtures.approve(talisay.owner(), UUID.fromString(api.body(ricoAtTalisay).get("id").asString()));
		String memberId = api.body(api.get("/api/v1/businesses/" + banilad.id() + "/members", banilad.owner().session()))
			.valueStream()
			.filter(m -> m.get("email").asString().equals("rico@example.com"))
			.findFirst()
			.orElseThrow()
			.get("id")
			.asString();

		var result = api.post("/api/v1/businesses/" + banilad.id() + "/members/" + memberId + "/deactivate",
				Map.of("reason", "Left the job"), banilad.owner().session());

		assertThat(api.body(result).get("status").asString()).isEqualTo("deactivated");
		var memberships = api.body(api.get("/api/v1/me/memberships", rico.session()));
		assertThat(memberships).hasSize(1);
		assertThat(memberships.get(0).get("businessId").asString()).isEqualTo(talisay.id().toString());
	}

	@Test
	void customRolesCannotManageStaffOrBilling() {
		var venue = fixtures.venue("banilad");

		var result = api.post("/api/v1/businesses/" + venue.id() + "/roles",
				Map.of("name", "Supervisor", "kind", "manager", "permissions", List.of("calendar.view", "staff.manage")),
				venue.owner().session());

		assertThat(result).hasStatus(400);
	}

	@Test
	void theOwnerRoleCannotBeEdited() {
		var venue = fixtures.venue("banilad");

		var result = api.put("/api/v1/businesses/" + venue.id() + "/roles/" + fixtures.roleId(venue, "owner"),
				Map.of("name", "Boss", "permissions", List.of("calendar.view")), venue.owner().session());

		assertThat(result).hasStatus(409);
	}

	@Test
	void recordsWhoDidWhat() {
		var venue = fixtures.venue("banilad");
		fixtures.branch(venue, "Banilad");

		var actions = jdbc.sql("select action from platform.activity_logs where business_id = ? order by occurred_at")
			.param(venue.id())
			.query(String.class)
			.list();

		assertThat(actions).contains("business.created", "invitation.created", "invitation.claimed",
				"invitation.approved", "business.activated", "branch.created");
	}

	@Test
	void listsPublicPlans() {
		var plans = api.body(api.get("/api/v1/plans", null));

		assertThat(plans).hasSize(3);
		assertThat(plans.get(0).get("price").asLong()).isEqualTo(49900);
		assertThat(plans.get(0).at("/limits/staffSeats").asInt()).isEqualTo(2);
		assertThat(plans.get(2).at("/limits/staffSeats").isNull()).isTrue();
	}

}
