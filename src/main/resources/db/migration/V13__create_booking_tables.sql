-- Guests, quotes, holds and the allocations that keep two bookings off the same resource.
-- Instants are timestamptz; money is bigint centavos.

-- btree_gist lets an exclusion constraint compare uuid with "=" next to a range "&&".
create schema extensions;
comment on schema extensions is 'PostgreSQL extensions, kept out of public';
create extension btree_gist with schema extensions;

create schema customer;
comment on schema customer is 'Guests of a business and their verified contacts';

create schema booking;
comment on schema booking is 'Quotes, reservations, allocations, contact checks and guest links';

create table customer.customers (
    id             uuid        primary key default uuidv7(),
    business_id    uuid        not null references business.businesses (id),
    user_id        uuid        references identity.users (id),
    merged_into_id uuid,
    name           text        not null check (btrim(name) <> ''),
    email          text,
    phone          text,
    verified_at    timestamptz,
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now(),
    unique (business_id, id),
    foreign key (business_id, merged_into_id) references customer.customers (business_id, id),
    check (email is not null or phone is not null),
    check (merged_into_id is null or merged_into_id <> id)
);
comment on column customer.customers.phone is 'Normalized, for example +639171234567';
create unique index customers_email_uq on customer.customers (business_id, lower(email))
    where email is not null and merged_into_id is null;
create unique index customers_phone_uq on customer.customers (business_id, phone)
    where phone is not null and merged_into_id is null;

create table booking.quotes (
    id          uuid        primary key default uuidv7(),
    business_id uuid        not null references business.businesses (id),
    branch_id   uuid        not null,
    space_id    uuid        not null,
    policy_id   uuid        not null,
    customer_id uuid,
    starts_at   timestamptz not null,
    ends_at     timestamptz not null,
    expires_at  timestamptz not null,
    total       bigint      not null check (total >= 0),
    deposit     bigint      not null check (deposit >= 0),
    currency    text        not null default 'PHP' check (currency = 'PHP'),
    terms       jsonb       not null,
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now(),
    unique (business_id, id),
    foreign key (business_id, branch_id) references business.branches (business_id, id),
    foreign key (business_id, space_id) references venue.spaces (business_id, id),
    foreign key (business_id, policy_id) references venue.booking_policies (business_id, id),
    foreign key (business_id, customer_id) references customer.customers (business_id, id),
    check (ends_at > starts_at),
    check (deposit <= total)
);
comment on column booking.quotes.terms is 'Snapshot of the booking policy version and terms the guest saw';

create table booking.quote_lines (
    id               uuid          primary key default uuidv7(),
    business_id      uuid          not null references business.businesses (id),
    quote_id         uuid          not null,
    rule_id          uuid,
    service_id       uuid,
    kind             text          not null check (kind in ('rental', 'extra', 'discount')),
    label            text          not null,
    quantity         numeric(10,2) not null check (quantity > 0),
    unit_price       bigint        not null,
    amount           bigint        not null,
    deposit_eligible boolean       not null,
    starts_at        timestamptz,
    ends_at          timestamptz,
    sort_order       integer       not null,
    created_at       timestamptz   not null default now(),
    updated_at       timestamptz   not null default now(),
    unique (business_id, id),
    unique (quote_id, sort_order),
    foreign key (business_id, quote_id) references booking.quotes (business_id, id),
    foreign key (business_id, rule_id) references venue.pricing_rules (business_id, id),
    foreign key (business_id, service_id) references venue.additional_services (business_id, id),
    check ((kind = 'discount') = (amount < 0) or amount = 0)
);
comment on column booking.quote_lines.unit_price is 'Centavos per hour for rental lines, per unit for extras';

create table booking.reservations (
    id               uuid        primary key default uuidv7(),
    business_id      uuid        not null references business.businesses (id),
    branch_id        uuid        not null,
    space_id         uuid        not null,
    customer_id      uuid        not null,
    quote_id         uuid        not null unique,
    created_by       uuid        references identity.users (id),
    reference        text        not null unique,
    source           text        not null check (source in ('online', 'walk_in', 'phone', 'waitlist', 'series', 'play')),
    state            text        not null check (state in ('held', 'under_review', 'confirmed', 'checked_in', 'completed',
                                                           'expired', 'canceled', 'no_show')),
    starts_at        timestamptz not null,
    ends_at          timestamptz not null,
    hold_until       timestamptz,
    review_due       timestamptz,
    correction_until timestamptz,
    checked_terms_at timestamptz not null,
    total            bigint      not null check (total >= 0),
    deposit          bigint      not null check (deposit >= 0),
    currency         text        not null default 'PHP' check (currency = 'PHP'),
    staff_note       text,
    version          bigint      not null default 0,
    created_at       timestamptz not null default now(),
    updated_at       timestamptz not null default now(),
    unique (business_id, id),
    foreign key (business_id, branch_id) references business.branches (business_id, id),
    foreign key (business_id, space_id) references venue.spaces (business_id, id),
    foreign key (business_id, customer_id) references customer.customers (business_id, id),
    foreign key (business_id, quote_id) references booking.quotes (business_id, id),
    check (ends_at > starts_at),
    check (state <> 'held' or hold_until is not null)
);
comment on column booking.reservations.staff_note is 'Internal only; never in public responses';
create index reservations_branch_time_idx on booking.reservations (branch_id, starts_at);
create index reservations_space_time_idx on booking.reservations (space_id, starts_at);
create index reservations_customer_idx on booking.reservations (customer_id);
create index reservations_due_holds_idx on booking.reservations (hold_until) where state = 'held';

create table booking.reservation_items (
    id            uuid          primary key default uuidv7(),
    business_id   uuid          not null references business.businesses (id),
    reservation_id uuid         not null,
    quote_line_id uuid,
    service_id    uuid,
    kind          text          not null check (kind in ('rental', 'extra', 'discount', 'fee')),
    description   text          not null,
    quantity      numeric(10,2) not null check (quantity > 0),
    unit_price    bigint        not null,
    amount        bigint        not null,
    created_at    timestamptz   not null default now(),
    updated_at    timestamptz   not null default now(),
    unique (business_id, id),
    foreign key (business_id, reservation_id) references booking.reservations (business_id, id),
    foreign key (business_id, quote_line_id) references booking.quote_lines (business_id, id),
    foreign key (business_id, service_id) references venue.additional_services (business_id, id)
);
create index reservation_items_reservation_idx on booking.reservation_items (reservation_id);

create table booking.reservation_events (
    id             uuid        primary key default uuidv7(),
    business_id    uuid        not null references business.businesses (id),
    reservation_id uuid        not null,
    actor_id       uuid        references identity.users (id),
    old_state      text,
    new_state      text        not null,
    event_time     timestamptz not null,
    source         text        not null check (source in ('guest', 'staff', 'system', 'admin')),
    reason         text,
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now(),
    foreign key (business_id, reservation_id) references booking.reservations (business_id, id)
);
create index reservation_events_reservation_idx on booking.reservation_events (reservation_id, event_time);
create trigger reservation_events_append_only
    before update or delete on booking.reservation_events
    for each row execute function platform.reject_history_change();

-- Maintenance and other closures that block sections for a time.
create table booking.blocked_schedules (
    id          uuid        primary key default uuidv7(),
    business_id uuid        not null references business.businesses (id),
    branch_id   uuid        not null,
    created_by  uuid        not null,
    reason      text        not null check (btrim(reason) <> ''),
    starts_at   timestamptz not null,
    ends_at     timestamptz not null,
    state       text        not null check (state in ('active', 'canceled')),
    canceled_at timestamptz,
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now(),
    unique (business_id, id),
    foreign key (business_id, branch_id) references business.branches (business_id, id),
    foreign key (business_id, created_by) references access.business_members (business_id, id),
    check (ends_at > starts_at)
);

-- One row per reserved resource. Ranges include setup buffers and are half-open [start, end).
create table booking.allocations (
    id             uuid        primary key default uuidv7(),
    business_id    uuid        not null references business.businesses (id),
    resource_id    uuid        not null,
    reservation_id uuid,
    block_id       uuid,
    starts_at      timestamptz not null,
    ends_at        timestamptz not null,
    expires_at     timestamptz,
    blocking       boolean     not null default true,
    released_at    timestamptz,
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now(),
    foreign key (business_id, resource_id) references venue.resources (business_id, id),
    foreign key (business_id, reservation_id) references booking.reservations (business_id, id),
    foreign key (business_id, block_id) references booking.blocked_schedules (business_id, id),
    check (ends_at > starts_at),
    check (num_nonnulls(reservation_id, block_id) = 1),
    constraint allocations_no_overlap exclude using gist (
        resource_id with =,
        tstzrange(starts_at, ends_at, '[)') with &&
    ) where (blocking and released_at is null)
);
create index allocations_reservation_idx on booking.allocations (reservation_id);
create index allocations_block_idx on booking.allocations (block_id);

create table booking.contact_checks (
    id          uuid        primary key default uuidv7(),
    business_id uuid        not null references business.businesses (id),
    customer_id uuid,
    channel     text        not null check (channel in ('email', 'phone')),
    destination text        not null,
    purpose     text        not null check (purpose in ('booking', 'link_recovery')),
    code_digest text        not null,
    attempts    integer     not null default 0 check (attempts between 0 and 5),
    expires_at  timestamptz not null,
    verified_at timestamptz,
    used_at     timestamptz,
    state       text        not null check (state in ('pending', 'verified', 'failed')),
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now(),
    unique (business_id, id),
    foreign key (business_id, customer_id) references customer.customers (business_id, id)
);
comment on column booking.contact_checks.code_digest is 'SHA-256 of the one-time code; the code itself is never stored';

create table booking.booking_links (
    id             uuid        primary key default uuidv7(),
    business_id    uuid        not null references business.businesses (id),
    reservation_id uuid        not null,
    check_id       uuid,
    purpose        text        not null check (purpose in ('manage')),
    token_digest   text        not null unique,
    expires_at     timestamptz not null,
    revoked_at     timestamptz,
    used_at        timestamptz,
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now(),
    foreign key (business_id, reservation_id) references booking.reservations (business_id, id),
    foreign key (business_id, check_id) references booking.contact_checks (business_id, id)
);
create index booking_links_reservation_idx on booking.booking_links (reservation_id);

-- A repeated request with the same key returns the saved result instead of acting twice.
create table platform.request_keys (
    id          uuid        primary key default uuidv7(),
    business_id uuid        references business.businesses (id),
    actor_id    uuid        references identity.users (id),
    scope       text        not null,
    operation   text        not null,
    key         text        not null check (length(key) between 8 and 200),
    input_hash  text        not null,
    status_code integer,
    result      jsonb,
    expires_at  timestamptz not null,
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now(),
    unique (scope, operation, key)
);
create index request_keys_expiry_idx on platform.request_keys (expires_at);

-- Written in the same transaction as the change it announces; delivered afterward.
create table platform.outbox_events (
    id           uuid        primary key default uuidv7(),
    business_id  uuid        references business.businesses (id),
    topic        text        not null,
    payload      jsonb       not null,
    state        text        not null default 'pending' check (state in ('pending', 'published', 'failed')),
    attempts     integer     not null default 0,
    last_error   text,
    published_at timestamptz,
    retry_at     timestamptz,
    created_at   timestamptz not null default now(),
    updated_at   timestamptz not null default now()
);
create index outbox_events_pending_idx on platform.outbox_events (created_at) where state = 'pending';
