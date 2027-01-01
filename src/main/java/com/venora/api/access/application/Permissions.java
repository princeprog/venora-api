package com.venora.api.access.application;

import java.util.List;
import java.util.Set;

/** Permission codes from the role matrix (guide p. 4-6), seeded in migration V9. */
public final class Permissions {

	public static final String CALENDAR_VIEW = "calendar.view";

	public static final String BOOKINGS_MANAGE = "bookings.manage";

	public static final String BOOKINGS_OVERRIDE_POLICY = "bookings.override_policy";

	public static final String PAYMENTS_VERIFY = "payments.verify";

	public static final String REFUNDS_APPROVE = "refunds.approve";

	public static final String VENUE_MANAGE = "venue.manage";

	public static final String REPORTS_VIEW = "reports.view";

	public static final String CUSTOMERS_MANAGE = "customers.manage";

	public static final String STAFF_MANAGE = "staff.manage";

	public static final String BILLING_MANAGE = "billing.manage";

	public static final List<String> ALL = List.of(CALENDAR_VIEW, BOOKINGS_MANAGE, BOOKINGS_OVERRIDE_POLICY,
			PAYMENTS_VERIFY, REFUNDS_APPROVE, VENUE_MANAGE, REPORTS_VIEW, CUSTOMERS_MANAGE, STAFF_MANAGE, BILLING_MANAGE);

	/** Only the owner may hold these. */
	public static final Set<String> OWNER_ONLY = Set.of(STAFF_MANAGE, BILLING_MANAGE);

	public static final List<String> MANAGER_DEFAULT = List.of(CALENDAR_VIEW, BOOKINGS_MANAGE, BOOKINGS_OVERRIDE_POLICY,
			PAYMENTS_VERIFY, REFUNDS_APPROVE, VENUE_MANAGE, REPORTS_VIEW, CUSTOMERS_MANAGE);

	public static final List<String> RECEPTIONIST_DEFAULT = List.of(CALENDAR_VIEW, BOOKINGS_MANAGE, PAYMENTS_VERIFY,
			CUSTOMERS_MANAGE);

	/** What the platform team sees through an open support case. Never changes. */
	public static final Set<String> SUPPORT_READ = Set.of(CALENDAR_VIEW, REPORTS_VIEW, CUSTOMERS_MANAGE);

	private Permissions() {
	}

}
