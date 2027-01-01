package com.venora.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import com.venora.api.support.IntegrationTest;

/** Checks the rules PostgreSQL enforces by itself, with plain SQL. */
class SchemaTests extends IntegrationTest {

	private static final String ADMIN = "00000000-0000-0000-0000-0000000000a1";
	private static final String PERSON = "00000000-0000-0000-0000-0000000000a2";
	private static final String BUSINESS_1 = "00000000-0000-0000-0000-0000000000c1";
	private static final String BUSINESS_2 = "00000000-0000-0000-0000-0000000000c2";
	private static final String OWNER_ROLE_1 = "00000000-0000-0000-0000-0000000000d1";
	private static final String OWNER_ROLE_2 = "00000000-0000-0000-0000-0000000000d2";
	private static final String BRANCH_2 = "00000000-0000-0000-0000-0000000000e2";
	private static final String INVITE = "00000000-0000-0000-0000-0000000000f1";

	private String plan;

	@BeforeEach
	void twoBusinesses() {
		run("insert into identity.users (id, email, name) values ('%s', 'admin@example.com', 'Admin'), ('%s', 'ana@example.com', 'Ana')",
				ADMIN, PERSON);
		plan = jdbc.sql("select id from billing.subscription_plans where code = 'starter'").query(String.class).single();
		business(BUSINESS_1, "one", OWNER_ROLE_1);
		business(BUSINESS_2, "two", OWNER_ROLE_2);
		run("insert into business.branches (id, business_id, name, address, time_zone) values ('%s', '%s', 'Main', 'Cebu', 'Asia/Manila')",
				BRANCH_2, BUSINESS_2);
	}

	@Test
	void keepsPublicSchemaEmpty() {
		List<String> tables = jdbc.sql("select tablename from pg_tables where schemaname = 'public'")
			.query(String.class)
			.list();

		assertThat(tables).isEmpty();
	}

	@Test
	void treatsEmailsAsCaseInsensitive() {
		rejects("users_email_key", "insert into identity.users (email, name) values ('ANA@example.com', 'Other')");
	}

	@Test
	void rejectsRoleFromAnotherBusiness() {
		rejects("business_members_business_id_role_id_fkey",
				"insert into access.business_members (business_id, user_id, role_id) values ('%s', '%s', '%s')", BUSINESS_1,
				PERSON, OWNER_ROLE_2);
	}

	@Test
	void rejectsBranchFromAnotherBusiness() {
		invite(INVITE, "a");
		rejects("invitation_branches_business_id_branch_id_fkey",
				"insert into access.invitation_branches (business_id, invitation_id, branch_id) values ('%s', '%s', '%s')",
				BUSINESS_1, INVITE, BRANCH_2);
	}

	@Test
	void givesAPersonOneMembershipPerBusiness() {
		String member = "insert into access.business_members (business_id, user_id, role_id) values ('%s', '%s', '%s')";
		run(member, BUSINESS_1, PERSON, OWNER_ROLE_1);
		run(member, BUSINESS_2, PERSON, OWNER_ROLE_2);
		rejects("business_members_business_id_user_id_key", member, BUSINESS_1, PERSON, OWNER_ROLE_1);
	}

	@Test
	void allowsOneOpenOwnerLinkPerBusiness() {
		invite(INVITE, "a");
		rejects("invitations_one_open_owner_invite", inviteSql(), "00000000-0000-0000-0000-0000000000f2", BUSINESS_1,
				OWNER_ROLE_1, "b".repeat(64), ADMIN);
	}

	@Test
	void replacesAnOwnerLinkAfterRevokingIt() {
		invite(INVITE, "a");
		run("update access.invitations set status = 'revoked', revoked_at = now() where id = '%s'", INVITE);
		assertThatCode(() -> invite("00000000-0000-0000-0000-0000000000f2", "b")).doesNotThrowAnyException();
	}

	@Test
	void refusesToStoreARawToken() {
		rejects("invitations_token_digest_check", inviteSql(), INVITE, BUSINESS_1, OWNER_ROLE_1, "raw-token", ADMIN);
	}

	@Test
	void refusesAcceptanceWithoutAnApprovedMember() {
		invite(INVITE, "a");
		rejects("invitations_",
				"update access.invitations set status = 'accepted', accepted_at = now(), claimed_by = '%s', claimed_at = now() where id = '%s'",
				PERSON, INVITE);
	}

	@Test
	void storesTheFullApprovalPath() {
		String member = "00000000-0000-0000-0000-000000000091";
		invite(INVITE, "a");
		run("update access.invitations set status = 'awaiting_approval', claimed_by = '%s', claimed_at = now() where id = '%s'",
				PERSON, INVITE);
		run("insert into access.business_members (id, business_id, user_id, role_id, joined_at) values ('%s', '%s', '%s', '%s', now())",
				member, BUSINESS_1, PERSON, OWNER_ROLE_1);
		assertThatCode(() -> run(
				"update access.invitations set status = 'accepted', accepted_at = now(), accepted_member_id = '%s', decided_by = '%s', decided_at = now() where id = '%s'",
				member, ADMIN, INVITE))
			.doesNotThrowAnyException();
	}

	@Test
	void opensOneTrialPerBusiness() {
		String trial = "insert into billing.subscriptions (business_id, plan_id, state, trial_start, trial_end) values ('%s', '%s', 'trialing', now(), now() + interval '14 days')";
		run(trial, BUSINESS_1, plan);
		rejects("subscriptions_one_open_per_business", trial, BUSINESS_1, plan);
	}

	@Test
	void keepsActivityHistoryUnchanged() {
		run("insert into platform.activity_logs (actor_id, action, subject_kind, subject_id) values ('%s', 'business.created', 'business', '%s')",
				ADMIN, BUSINESS_1);
		rejects("append-only", "update platform.activity_logs set action = 'edited'");
	}

	@Test
	void keepsActivityHistoryUndeleted() {
		run("insert into platform.activity_logs (actor_id, action, subject_kind, subject_id) values ('%s', 'business.created', 'business', '%s')",
				ADMIN, BUSINESS_1);
		rejects("append-only", "delete from platform.activity_logs");
	}

	@Test
	void keepsVoucherCodesAndBrandColorsInShape() {
		rejects("vouchers_code_check", "insert into customer.vouchers (business_id, code, kind, value, starts_at, ends_at) values ('%s', 'lower case', 'amount', 100, now(), now() + interval '1 day')",
				BUSINESS_1);
		rejects("vouchers_check", "insert into customer.vouchers (business_id, code, kind, value, starts_at, ends_at) values ('%s', 'HALF', 'percent', 10001, now(), now() + interval '1 day')",
				BUSINESS_1);
		run("insert into customer.vouchers (business_id, code, kind, value, starts_at, ends_at) values ('%s', 'SAME-1', 'amount', 100, now(), now() + interval '1 day')",
				BUSINESS_1);
		assertThatCode(() -> run("insert into customer.vouchers (business_id, code, kind, value, starts_at, ends_at) values ('%s', 'SAME-1', 'amount', 100, now(), now() + interval '1 day')",
				BUSINESS_2)).doesNotThrowAnyException();
		rejects("vouchers_code_uq", "insert into customer.vouchers (business_id, code, kind, value, starts_at, ends_at) values ('%s', 'SAME-1', 'amount', 100, now(), now() + interval '1 day')",
				BUSINESS_1);
		rejects("businesses_brand_color_check", "update business.businesses set brand_color = 'blue' where id = '%s'",
				BUSINESS_1);
	}

	@Test
	void keepsPlayerProfilesInShape() {
		rejects("player_profiles_display_name_check",
				"insert into play.player_profiles (user_id, display_name) values ('%s', '  ')", PERSON);
		rejects("player_profiles_skill_check",
				"insert into play.player_profiles (user_id, display_name, skill) values ('%s', 'Ana', 'pro')", PERSON);
		rejects("player_profiles_sports_check",
				"insert into play.player_profiles (user_id, display_name, sports) values ('%s', 'Ana', '{}')", PERSON);
		run("insert into play.player_profiles (user_id, display_name) values ('%s', 'Ana')", PERSON);
		rejects("player_profiles_user_id_key",
				"insert into play.player_profiles (user_id, display_name) values ('%s', 'Ana again')", PERSON);
	}

	private void business(String id, String slug, String ownerRole) {
		run("insert into business.businesses (id, created_by, initial_plan_id, name, slug, type, owner_email, cycle) values ('%s', '%s', '%s', 'Venue', '%s', 'badminton', 'owner@example.com', 'monthly')",
				id, ADMIN, plan, slug);
		run("insert into access.roles (id, business_id, name, kind, editable) values ('%s', '%s', 'Owner', 'owner', false)",
				ownerRole, id);
	}

	private void invite(String id, String digestChar) {
		run(inviteSql(), id, BUSINESS_1, OWNER_ROLE_1, digestChar.repeat(64), ADMIN);
	}

	private static String inviteSql() {
		return "insert into access.invitations (id, business_id, role_id, purpose, invitee_name, token_digest, sent_by, expires_at) values ('%s', '%s', '%s', 'first_owner', 'Ana', '%s', '%s', now() + interval '24 hours')";
	}

	private void run(String sql, Object... values) {
		jdbc.sql(sql.formatted(values)).update();
	}

	private void rejects(String rule, String sql, Object... values) {
		assertThatThrownBy(() -> run(sql, values)).hasMessageContaining(rule);
	}

}
