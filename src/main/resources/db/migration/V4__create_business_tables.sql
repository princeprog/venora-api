create table business.businesses (
    id                   uuid        primary key default uuidv7(),
    created_by           uuid        not null references identity.users (id),
    initial_plan_id      uuid        not null references billing.subscription_plans (id),
    name                 text        not null check (btrim(name) <> ''),
    slug                 text        not null unique check (slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$'),
    type                 text        not null,
    owner_email          text        not null,
    cycle                text        not null check (cycle in ('monthly')),
    state                text        not null default 'pending' check (state in ('pending', 'active', 'archived')),
    logo_url             text,
    contact              jsonb       not null default '{}',
    payment_instructions jsonb,
    activated_at         timestamptz,
    published_at         timestamptz,
    created_at           timestamptz not null default now(),
    updated_at           timestamptz not null default now(),
    -- Pending until the platform admin approves the first owner.
    check (state <> 'pending' or activated_at is null),
    check (state <> 'active' or activated_at is not null),
    check (published_at is null or activated_at is not null)
);

-- unique (business_id, id) lets other tables reference a row together with its business,
-- so one business can never point at another's data.
create table business.branches (
    id          uuid        primary key default uuidv7(),
    business_id uuid        not null references business.businesses (id),
    name        text        not null check (btrim(name) <> ''),
    address     text        not null,
    time_zone   text        not null,
    phone       text,
    active      boolean     not null default true,
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now(),
    unique (business_id, name),
    unique (business_id, id)
);
comment on column business.branches.time_zone is 'IANA name, for example Asia/Manila';
