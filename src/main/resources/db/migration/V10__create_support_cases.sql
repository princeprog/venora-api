-- The platform team has no automatic right to a venue's customer records.
-- Opening a case records the purpose and gives time-limited access to that one business.
create table platform.support_cases (
    id                uuid        primary key default uuidv7(),
    business_id       uuid        not null references business.businesses (id),
    assigned_admin_id uuid        references identity.users (id),
    requester_id      uuid        references identity.users (id),
    contact           text        not null,
    purpose           text        not null check (btrim(purpose) <> ''),
    state             text        not null default 'open' check (state in ('open', 'closed')),
    access_until      timestamptz,
    outcome           text,
    closed_at         timestamptz,
    created_at        timestamptz not null default now(),
    updated_at        timestamptz not null default now(),
    unique (business_id, id),
    check ((state = 'closed') = (closed_at is not null))
);
create index support_cases_business_idx on platform.support_cases (business_id, state);

alter table platform.activity_logs add column case_id uuid references platform.support_cases (id);
