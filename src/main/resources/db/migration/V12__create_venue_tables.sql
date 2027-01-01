-- Venue inventory and rules. Times of day and dates are in the branch time zone.
create schema venue;
comment on schema venue is 'Spaces, physical resources, hours, booking policies, prices and extras';

create table venue.space_categories (
    id          uuid        primary key default uuidv7(),
    business_id uuid        not null references business.businesses (id),
    name        text        not null check (btrim(name) <> ''),
    sport       text,
    description text,
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now(),
    unique (business_id, name),
    unique (business_id, id)
);

-- What a guest books. Archive instead of deleting so past bookings keep their reference.
create table venue.spaces (
    id           uuid        primary key default uuidv7(),
    business_id  uuid        not null references business.businesses (id),
    branch_id    uuid        not null,
    category_id  uuid        not null,
    name         text        not null check (btrim(name) <> ''),
    description  text,
    capacity     integer     not null check (capacity > 0),
    base_hourly  bigint      not null check (base_hourly >= 0),
    status       text        not null default 'active' check (status in ('active', 'inactive', 'archived')),
    published_at timestamptz,
    created_at   timestamptz not null default now(),
    updated_at   timestamptz not null default now(),
    unique (branch_id, name),
    unique (business_id, id),
    foreign key (business_id, branch_id) references business.branches (business_id, id),
    foreign key (business_id, category_id) references venue.space_categories (business_id, id),
    check (status = 'active' or published_at is null)
);
comment on column venue.spaces.base_hourly is 'Centavos per hour, used when no pricing rule applies';
create index spaces_branch_idx on venue.spaces (business_id, branch_id);

create table venue.space_images (
    id          uuid        primary key default uuidv7(),
    business_id uuid        not null references business.businesses (id),
    space_id    uuid        not null,
    url         text        not null,
    alt_text    text        not null,
    sort_order  integer     not null check (sort_order >= 0),
    mime_type   text        not null check (mime_type in ('image/jpeg', 'image/png', 'image/webp')),
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now(),
    unique (space_id, sort_order) deferrable initially deferred,
    foreign key (business_id, space_id) references venue.spaces (business_id, id)
);
comment on column venue.space_images.url is 'Private storage key; served through the API';

create table venue.amenities (
    id          uuid        primary key default uuidv7(),
    business_id uuid        not null references business.businesses (id),
    name        text        not null check (btrim(name) <> ''),
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now(),
    unique (business_id, name),
    unique (business_id, id)
);

create table venue.space_amenities (
    id          uuid        primary key default uuidv7(),
    business_id uuid        not null references business.businesses (id),
    space_id    uuid        not null,
    amenity_id  uuid        not null,
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now(),
    unique (space_id, amenity_id),
    foreign key (business_id, space_id) references venue.spaces (business_id, id),
    foreign key (business_id, amenity_id) references venue.amenities (business_id, id)
);

-- Weekly opening hours. space_id null means the branch default. ISO weekday: 1 = Monday.
create table venue.operating_hours (
    id             uuid        primary key default uuidv7(),
    business_id    uuid        not null references business.businesses (id),
    branch_id      uuid        not null,
    space_id       uuid,
    weekday        integer     not null check (weekday between 1 and 7),
    opens          time        not null,
    closes         time        not null,
    effective_from date        not null,
    effective_to   date,
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now(),
    foreign key (business_id, branch_id) references business.branches (business_id, id),
    foreign key (business_id, space_id) references venue.spaces (business_id, id),
    check (closes > opens),
    check (effective_to is null or effective_to >= effective_from)
);
create index operating_hours_lookup_idx on venue.operating_hours (branch_id, space_id, weekday);

-- A dated change: closed all day, or different hours. Deactivate instead of deleting.
create table venue.calendar_exceptions (
    id          uuid        primary key default uuidv7(),
    business_id uuid        not null references business.businesses (id),
    branch_id   uuid        not null,
    space_id    uuid,
    local_date  date        not null,
    closed      boolean     not null,
    opens       time,
    closes      time,
    reason      text        not null check (btrim(reason) <> ''),
    active      boolean     not null default true,
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now(),
    foreign key (business_id, branch_id) references business.branches (business_id, id),
    foreign key (business_id, space_id) references venue.spaces (business_id, id),
    check (closed or (opens is not null and closes is not null and closes > opens)),
    check (not closed or (opens is null and closes is null))
);
create index calendar_exceptions_lookup_idx on venue.calendar_exceptions (branch_id, local_date) where active;

-- One policy version applies per space and date: the highest version whose start_date has passed.
create table venue.booking_policies (
    id               uuid        primary key default uuidv7(),
    business_id      uuid        not null references business.businesses (id),
    space_id         uuid        not null,
    version          integer     not null check (version > 0),
    start_date       date        not null,
    interval_min     integer     not null check (interval_min between 5 and 240),
    min_duration_min integer     not null check (min_duration_min > 0),
    max_duration_min integer     not null,
    notice_min       integer     not null check (notice_min >= 0),
    buffer_min       integer     not null check (buffer_min >= 0),
    hold_min         integer     not null check (hold_min between 1 and 1440),
    grace_min        integer     not null check (grace_min >= 0),
    deposit_bps      integer     not null check (deposit_bps between 0 and 10000),
    cancel_min       integer     not null check (cancel_min >= 0),
    terms            jsonb       not null default '{}',
    created_at       timestamptz not null default now(),
    updated_at       timestamptz not null default now(),
    unique (space_id, version),
    unique (business_id, id),
    foreign key (business_id, space_id) references venue.spaces (business_id, id),
    check (max_duration_min >= min_duration_min),
    check (min_duration_min % interval_min = 0 and max_duration_min % interval_min = 0)
);

-- Special-date rules outrank weekly rules, which outrank the base rate. Ties are rejected at setup.
create table venue.pricing_rules (
    id           uuid        primary key default uuidv7(),
    business_id  uuid        not null references business.businesses (id),
    space_id     uuid        not null,
    name         text        not null check (btrim(name) <> ''),
    priority     integer     not null check (priority between 0 and 1000),
    weekday      integer     check (weekday between 1 and 7),
    special_date date,
    starts       time        not null,
    ends         time        not null,
    hourly_rate  bigint      not null check (hourly_rate >= 0),
    valid_from   date        not null,
    valid_to     date,
    created_at   timestamptz not null default now(),
    updated_at   timestamptz not null default now(),
    unique (business_id, id),
    foreign key (business_id, space_id) references venue.spaces (business_id, id),
    check (ends > starts),
    check ((weekday is null) <> (special_date is null)),
    -- valid_to one day before valid_from withdraws a rule that never took effect, keeping it as history.
    check (valid_to is null or valid_to >= valid_from - 1)
);
comment on column venue.pricing_rules.hourly_rate is 'Centavos per hour';
create index pricing_rules_space_idx on venue.pricing_rules (space_id);

-- Physical sections, equipment and staff. A booking allocates every resource its space maps to.
create table venue.resources (
    id          uuid        primary key default uuidv7(),
    business_id uuid        not null references business.businesses (id),
    branch_id   uuid        not null,
    member_id   uuid,
    name        text        not null check (btrim(name) <> ''),
    kind        text        not null check (kind in ('section', 'equipment', 'staff')),
    status      text        not null default 'active' check (status in ('active', 'inactive')),
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now(),
    unique (branch_id, name),
    unique (business_id, id),
    foreign key (business_id, branch_id) references business.branches (business_id, id),
    foreign key (business_id, member_id) references access.business_members (business_id, id),
    check ((kind = 'staff') = (member_id is not null))
);

create table venue.space_resources (
    id          uuid        primary key default uuidv7(),
    business_id uuid        not null references business.businesses (id),
    space_id    uuid        not null,
    resource_id uuid        not null,
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now(),
    unique (space_id, resource_id),
    foreign key (business_id, space_id) references venue.spaces (business_id, id),
    foreign key (business_id, resource_id) references venue.resources (business_id, id)
);

-- Extras sold with a booking: rentals reserve units, consumables reduce stock, services may need staff.
create table venue.additional_services (
    id               uuid        primary key default uuidv7(),
    business_id      uuid        not null references business.businesses (id),
    branch_id        uuid        not null,
    name             text        not null check (btrim(name) <> ''),
    kind             text        not null check (kind in ('rental', 'consumable', 'service')),
    price            bigint      not null check (price >= 0),
    units_required   integer     not null default 1 check (units_required >= 1),
    deposit_eligible boolean     not null default false,
    active           boolean     not null default true,
    created_at       timestamptz not null default now(),
    updated_at       timestamptz not null default now(),
    unique (branch_id, name),
    unique (business_id, id),
    foreign key (business_id, branch_id) references business.branches (business_id, id)
);
comment on column venue.additional_services.price is 'Centavos per unit (consumables) or per booking (rentals, services)';

create table venue.service_resources (
    id          uuid        primary key default uuidv7(),
    business_id uuid        not null references business.businesses (id),
    service_id  uuid        not null,
    resource_id uuid        not null,
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now(),
    unique (service_id, resource_id),
    foreign key (business_id, service_id) references venue.additional_services (business_id, id),
    foreign key (business_id, resource_id) references venue.resources (business_id, id)
);
