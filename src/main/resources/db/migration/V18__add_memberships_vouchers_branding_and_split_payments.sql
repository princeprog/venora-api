-- Release 3 (guide p. 49 and p. 58): customer notes and merges, memberships, vouchers and their redemptions,
-- custom branding, and split payments for a private rental.

-- Staff notes about a guest. Internal only: never in a public response. Append-only.
create table customer.customer_notes (
    id          uuid        primary key default uuidv7(),
    business_id uuid        not null references business.businesses (id),
    customer_id uuid        not null,
    author_id   uuid        not null,
    note        text        not null check (btrim(note) <> '' and length(note) <= 2000),
    recorded_at timestamptz not null,
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now(),
    unique (business_id, id),
    foreign key (business_id, customer_id) references customer.customers (business_id, id),
    foreign key (business_id, author_id) references access.business_members (business_id, id)
);
create index customer_notes_customer_idx on customer.customer_notes (business_id, customer_id, recorded_at desc);

-- When a duplicate guest was merged, and by whom. The merged record keeps its bookings and history.
alter table customer.customers
    add column merged_at timestamptz,
    add column merged_by uuid references identity.users (id),
    add constraint customers_merged_check check ((merged_into_id is null) = (merged_at is null));
create index customers_merged_into_idx on customer.customers (business_id, merged_into_id) where merged_into_id is not null;

-- A sports membership of one guest: a discount on court rental while it is valid on the service date.
create table customer.memberships (
    id            uuid        primary key default uuidv7(),
    business_id   uuid        not null references business.businesses (id),
    customer_id   uuid        not null,
    name          text        not null check (btrim(name) <> '' and length(name) <= 120),
    valid_from    date        not null,
    valid_to      date,
    discount_bps  integer     not null check (discount_bps between 1 and 10000),
    state         text        not null default 'active' check (state in ('active', 'canceled')),
    canceled_at   timestamptz,
    cancel_reason text,
    created_by    uuid        references identity.users (id),
    created_at    timestamptz not null default now(),
    updated_at    timestamptz not null default now(),
    unique (business_id, id),
    foreign key (business_id, customer_id) references customer.customers (business_id, id),
    check (valid_to is null or valid_to >= valid_from),
    check ((state = 'canceled') = (canceled_at is not null))
);
create index memberships_customer_idx on customer.memberships (business_id, customer_id);
comment on column customer.memberships.valid_to is 'Inclusive, in the branch time zone; null means open-ended';

-- A discount code. kind percent: value in basis points; kind amount: value in centavos.
create table customer.vouchers (
    id          uuid        primary key default uuidv7(),
    business_id uuid        not null references business.businesses (id),
    code        text        not null check (code ~ '^[A-Z0-9-]{3,32}$'),
    description text        check (length(description) <= 200),
    kind        text        not null check (kind in ('percent', 'amount')),
    value       bigint      not null check (value > 0),
    starts_at   timestamptz not null,
    ends_at     timestamptz not null,
    max_uses    integer     check (max_uses > 0),
    per_guest   integer     check (per_guest > 0),
    active      boolean     not null default true,
    created_by  uuid        references identity.users (id),
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now(),
    unique (business_id, id),
    check (ends_at > starts_at),
    check (kind <> 'percent' or value <= 10000)
);
create unique index vouchers_code_uq on customer.vouchers (business_id, code);
comment on column customer.vouchers.starts_at is 'A quote may use the code from this instant until ends_at';

-- One use of a voucher by one booking. Held at checkout, used once the booking is confirmed, released when the
-- hold expires or the booking is canceled before confirmation. Held and used redemptions count toward the limits.
create table customer.voucher_redemptions (
    id             uuid        primary key default uuidv7(),
    business_id    uuid        not null references business.businesses (id),
    voucher_id     uuid        not null,
    customer_id    uuid        not null,
    reservation_id uuid        not null,
    discount       bigint      not null check (discount >= 0),
    state          text        not null check (state in ('held', 'used', 'released')),
    used_at        timestamptz,
    released_at    timestamptz,
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now(),
    unique (business_id, id),
    unique (reservation_id, voucher_id),
    foreign key (business_id, voucher_id) references customer.vouchers (business_id, id),
    foreign key (business_id, customer_id) references customer.customers (business_id, id),
    foreign key (business_id, reservation_id) references booking.reservations (business_id, id),
    check ((state = 'used') = (used_at is not null)),
    check ((state = 'released') = (released_at is not null))
);
create index voucher_redemptions_voucher_idx on customer.voucher_redemptions (voucher_id, state);
create index voucher_redemptions_customer_idx on customer.voucher_redemptions (business_id, customer_id);

-- The quote remembers the guest it was priced for (membership) and the voucher it applied.
alter table booking.quotes
    add column voucher_id uuid,
    add constraint quotes_voucher_fk foreign key (business_id, voucher_id) references customer.vouchers (business_id, id);

-- Custom branding (Business plan): shown on the public venue page only while the plan includes it.
alter table business.businesses
    add column brand_color  text check (brand_color ~ '^#[0-9a-f]{6}$'),
    add column welcome_text text check (length(welcome_text) <= 280),
    add column logo_key     text check (length(logo_key) <= 300),
    add column logo_type    text check (logo_type in ('image/jpeg', 'image/png', 'image/webp')),
    add check ((logo_key is null) = (logo_type is null));
comment on column business.businesses.brand_color is 'Custom branding (Business plan): the booking page accent, dark enough for white text';
comment on column business.businesses.logo_key is 'An uploaded logo in private storage, served on the booking page';

-- Split payments. A share is part of one booking's price owed by one player, paid to the venue (a proof the
-- staff verify, counted once as a payment of the booking) or to the organizer (never a venue receipt).
create schema play;

create table play.split_shares (
    id             uuid        primary key default uuidv7(),
    business_id    uuid        not null references business.businesses (id),
    reservation_id uuid        not null,
    participant_id uuid,
    customer_id    uuid,
    label          text        not null check (btrim(label) <> '' and length(label) <= 80),
    amount_due     bigint      not null check (amount_due > 0),
    recipient      text        not null check (recipient in ('venue', 'organizer')),
    state          text        not null default 'open' check (state in ('open', 'paid', 'canceled')),
    token_digest   text        not null unique,
    expires_at     timestamptz not null,
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now(),
    unique (business_id, id),
    foreign key (business_id, reservation_id) references booking.reservations (business_id, id),
    foreign key (business_id, customer_id) references customer.customers (business_id, id)
);
create index split_shares_reservation_idx on play.split_shares (reservation_id);
comment on column play.split_shares.participant_id is 'A Venora Play participant (Release 4); null for a private split';

create table play.contributions (
    id           uuid        primary key default uuidv7(),
    business_id  uuid        not null references business.businesses (id),
    share_id     uuid        not null,
    attempt_id   uuid        unique,
    payment_id   uuid        unique,
    confirmed_by uuid        references identity.users (id),
    payer_name   text        not null check (btrim(payer_name) <> '' and length(payer_name) <= 120),
    amount       bigint      not null check (amount > 0),
    recipient    text        not null check (recipient in ('venue', 'organizer')),
    reference    text        check (length(reference) <= 100),
    paid_at      timestamptz,
    state        text        not null check (state in ('submitted', 'confirmed', 'rejected')),
    created_at   timestamptz not null default now(),
    updated_at   timestamptz not null default now(),
    unique (business_id, id),
    foreign key (business_id, share_id) references play.split_shares (business_id, id),
    foreign key (business_id, attempt_id) references payment.payment_attempts (business_id, id),
    foreign key (business_id, payment_id) references payment.payments (business_id, id),
    -- A venue contribution is a proof until staff verify it; once confirmed it is exactly one payment.
    check (recipient = 'organizer' or attempt_id is not null),
    check (recipient = 'organizer' or state <> 'confirmed' or payment_id is not null),
    check (recipient = 'venue' or (attempt_id is null and payment_id is null)),
    check ((state = 'confirmed') = (paid_at is not null))
);
create index contributions_share_idx on play.contributions (share_id);
