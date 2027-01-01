-- Release 2: repeat bookings and the waiting list.

-- A repeat booking. Each selected date is its own reservation with its own reference, balance and history.
create table booking.reservation_series (
    id           uuid        primary key default uuidv7(),
    business_id  uuid        not null references business.businesses (id),
    branch_id    uuid        not null,
    space_id     uuid        not null,
    customer_id  uuid        not null,
    created_by   uuid        references identity.users (id),
    recurrence   text        not null check (recurrence in ('weekly')),
    first_start  timestamptz not null,
    duration_min integer     not null check (duration_min > 0),
    until_date   date        not null,
    state        text        not null check (state in ('active', 'canceled')),
    created_at   timestamptz not null default now(),
    updated_at   timestamptz not null default now(),
    unique (business_id, id),
    foreign key (business_id, branch_id) references business.branches (business_id, id),
    foreign key (business_id, space_id) references venue.spaces (business_id, id),
    foreign key (business_id, customer_id) references customer.customers (business_id, id)
);
comment on column booking.reservation_series.first_start is 'First occurrence; later dates keep its local time in the branch time zone';

alter table booking.reservations add column series_id uuid;
alter table booking.reservations
    add constraint reservations_series_fk foreign key (business_id, series_id)
        references booking.reservation_series (business_id, id);
create index reservations_series_idx on booking.reservations (series_id, starts_at) where series_id is not null;

-- A guest waiting for a taken time. The oldest eligible request is offered first.
create table booking.waitlist_entries (
    id           uuid        primary key default uuidv7(),
    business_id  uuid        not null references business.businesses (id),
    branch_id    uuid        not null,
    space_id     uuid        not null,
    customer_id  uuid        not null,
    created_by   uuid        references identity.users (id),
    starts_at    timestamptz not null,
    ends_at      timestamptz not null,
    queued_at    timestamptz not null,
    state        text        not null check (state in ('waiting', 'offered', 'booked', 'lapsed', 'canceled')),
    needs        jsonb       not null default '{}',
    token_digest text        not null unique,
    closed_at    timestamptz,
    close_reason text,
    created_at   timestamptz not null default now(),
    updated_at   timestamptz not null default now(),
    unique (business_id, id),
    foreign key (business_id, branch_id) references business.branches (business_id, id),
    foreign key (business_id, space_id) references venue.spaces (business_id, id),
    foreign key (business_id, customer_id) references customer.customers (business_id, id),
    check (ends_at > starts_at),
    check ((state in ('waiting', 'offered')) = (closed_at is null))
);
comment on column booking.waitlist_entries.token_digest is 'SHA-256 of the guest''s private link to the entry';
comment on column booking.waitlist_entries.needs is 'Court requirements and a note from the guest; never public';
create index waitlist_entries_queue_idx on booking.waitlist_entries (branch_id, queued_at) where state = 'waiting';
create unique index waitlist_entries_once_uq on booking.waitlist_entries (space_id, customer_id, starts_at, ends_at)
    where state in ('waiting', 'offered');

-- An exclusive offer of an opened time. Its allocations block the space until it is accepted, declined or expires.
create table booking.waitlist_offers (
    id             uuid        primary key default uuidv7(),
    business_id    uuid        not null references business.businesses (id),
    entry_id       uuid        not null,
    reservation_id uuid,
    offered_at     timestamptz not null,
    expires_at     timestamptz not null,
    answered_at    timestamptz,
    state          text        not null check (state in ('offered', 'accepted', 'declined', 'expired', 'withdrawn')),
    token_digest   text        not null unique,
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now(),
    unique (business_id, id),
    foreign key (business_id, entry_id) references booking.waitlist_entries (business_id, id),
    foreign key (business_id, reservation_id) references booking.reservations (business_id, id),
    check (expires_at > offered_at),
    check ((state = 'accepted') = (reservation_id is not null)),
    check ((state = 'offered') = (answered_at is null))
);
comment on column booking.waitlist_offers.token_digest is 'SHA-256 of the private offer link sent to the guest';
create unique index waitlist_offers_live_uq on booking.waitlist_offers (entry_id) where state = 'offered';
create index waitlist_offers_due_idx on booking.waitlist_offers (expires_at) where state = 'offered';

-- An allocation now belongs to exactly one reservation, live offer or closure.
alter table booking.allocations add column offer_id uuid;
alter table booking.allocations
    add constraint allocations_offer_fk foreign key (business_id, offer_id)
        references booking.waitlist_offers (business_id, id);
do $$
declare
    old_check text;
begin
    select conname into strict old_check
    from pg_constraint
    where conrelid = 'booking.allocations'::regclass and contype = 'c'
      and pg_get_constraintdef(oid) like '%num_nonnulls(reservation_id, block_id)%';
    execute format('alter table booking.allocations drop constraint %I', old_check);
end $$;
alter table booking.allocations
    add constraint allocations_one_owner check (num_nonnulls(reservation_id, block_id, offer_id) = 1);
create index allocations_offer_idx on booking.allocations (offer_id) where offer_id is not null;
