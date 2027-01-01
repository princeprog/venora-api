create table access.roles (
    id          uuid        primary key default uuidv7(),
    business_id uuid        not null references business.businesses (id),
    name        text        not null check (btrim(name) <> ''),
    kind        text        not null check (kind in ('owner', 'manager', 'receptionist')),
    editable    boolean     not null default true,
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now(),
    unique (business_id, name),
    unique (business_id, id)
);
create unique index roles_one_owner_role_per_business
    on access.roles (business_id) where kind = 'owner';

create table access.permissions (
    id         uuid        primary key default uuidv7(),
    code       text        not null unique,
    label      text        not null,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);

create table access.role_permissions (
    id            uuid        primary key default uuidv7(),
    business_id   uuid        not null references business.businesses (id),
    role_id       uuid        not null,
    permission_id uuid        not null references access.permissions (id),
    created_at    timestamptz not null default now(),
    updated_at    timestamptz not null default now(),
    unique (role_id, permission_id),
    foreign key (business_id, role_id) references access.roles (business_id, id)
);

-- Created only when an invitation is approved.
create table access.business_members (
    id             uuid        primary key default uuidv7(),
    business_id    uuid        not null references business.businesses (id),
    user_id        uuid        not null references identity.users (id),
    role_id        uuid        not null,
    status         text        not null default 'active' check (status in ('active', 'deactivated')),
    joined_at      timestamptz,
    deactivated_at timestamptz,
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now(),
    unique (business_id, user_id),
    unique (business_id, id),
    foreign key (business_id, role_id) references access.roles (business_id, id),
    check ((status = 'deactivated') = (deactivated_at is not null))
);
create index business_members_user_id_idx on access.business_members (user_id);

create table access.branch_assignments (
    id          uuid        primary key default uuidv7(),
    business_id uuid        not null references business.businesses (id),
    member_id   uuid        not null,
    branch_id   uuid        not null,
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now(),
    unique (member_id, branch_id),
    foreign key (business_id, member_id) references access.business_members (business_id, id),
    foreign key (business_id, branch_id) references business.branches (business_id, id)
);
