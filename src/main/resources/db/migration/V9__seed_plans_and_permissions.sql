-- Plan prices and limits from the project guide (p. 16). They are pilot hypotheses:
-- change terms by adding a new version, never by editing these rows.
insert into billing.subscription_plans (code, version, name, cycle, price, currency, trial_days, grace_days)
values ('starter', 1, 'Starter', 'monthly', 49900, 'PHP', 14, 3),
       ('professional', 1, 'Professional', 'monthly', 99900, 'PHP', 14, 3),
       ('business', 1, 'Business', 'monthly', 199900, 'PHP', 14, 3);

-- limit_value null means unlimited. Seats exclude the owner.
insert into billing.plan_features (plan_id, feature_code, enabled, limit_value)
select p.id, f.feature_code, f.enabled, f.limit_value
from billing.subscription_plans p
join (values
    ('starter', 'branches', true, 1), ('starter', 'spaces', true, 2), ('starter', 'staff_seats', true, 2),
    ('starter', 'waitlist', false, null), ('starter', 'series', false, null),
    ('starter', 'advanced_analytics', false, null), ('starter', 'custom_branding', false, null),
    ('professional', 'branches', true, 3), ('professional', 'spaces', true, 10), ('professional', 'staff_seats', true, 10),
    ('professional', 'waitlist', true, null), ('professional', 'series', true, null),
    ('professional', 'advanced_analytics', true, null), ('professional', 'custom_branding', false, null),
    ('business', 'branches', true, null), ('business', 'spaces', true, null), ('business', 'staff_seats', true, null),
    ('business', 'waitlist', true, null), ('business', 'series', true, null),
    ('business', 'advanced_analytics', true, null), ('business', 'custom_branding', true, null)
) as f (plan_code, feature_code, enabled, limit_value) on f.plan_code = p.code and p.version = 1;

-- Permission codes from the role matrix (guide p. 4-6). Roles get them per business.
insert into access.permissions (code, label)
values ('calendar.view', 'View calendar and daily activity'),
       ('bookings.manage', 'Create, move or cancel bookings'),
       ('bookings.override_policy', 'Book or change outside the booking policy'),
       ('payments.verify', 'Verify payments and check in guests'),
       ('refunds.approve', 'Approve refunds and policy exceptions'),
       ('venue.manage', 'Change branches, spaces, hours and prices'),
       ('reports.view', 'View financial reports and exports'),
       ('customers.manage', 'View and manage customers'),
       ('staff.manage', 'Invite staff and manage permissions'),
       ('billing.manage', 'Manage the subscription and billing');
