create table identity.users (
    id             uuid        primary key default uuidv7(),
    email          text        not null check (email = btrim(email) and email <> ''),
    name           text        not null check (btrim(name) <> ''),
    phone          text,
    verified_at    timestamptz,
    platform_admin boolean     not null default false,
    state          text        not null default 'active' check (state in ('active', 'disabled')),
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now()
);
-- Ana@x.com and ana@x.com are the same account.
create unique index users_email_key on identity.users (lower(email));

-- Kept apart from users so ordinary account queries never load the hash.
create table identity.password_credentials (
    id            uuid        primary key default uuidv7(),
    user_id       uuid        not null unique references identity.users (id),
    password_hash text        not null check (password_hash <> ''),
    changed_at    timestamptz not null default now(),
    created_at    timestamptz not null default now(),
    updated_at    timestamptz not null default now()
);

-- Tokens are stored only as a lowercase hex SHA-256 digest.
create table identity.password_resets (
    id           uuid        primary key default uuidv7(),
    user_id      uuid        not null references identity.users (id),
    issued_by    uuid        not null references identity.users (id),
    token_digest text        not null unique check (token_digest ~ '^[0-9a-f]{64}$'),
    expires_at   timestamptz not null,
    used_at      timestamptz,
    revoked_at   timestamptz,
    created_at   timestamptz not null default now(),
    updated_at   timestamptz not null default now(),
    check (expires_at > created_at),
    check (used_at is null or revoked_at is null)
);
-- A new reset link replaces the previous one.
create unique index password_resets_one_open_per_user
    on identity.password_resets (user_id) where used_at is null and revoked_at is null;

create table identity.sessions (
    id           uuid        primary key default uuidv7(),
    user_id      uuid        not null references identity.users (id),
    token_digest text        not null unique check (token_digest ~ '^[0-9a-f]{64}$'),
    expires_at   timestamptz not null,
    revoked_at   timestamptz,
    last_seen_at timestamptz not null default now(),
    created_at   timestamptz not null default now(),
    updated_at   timestamptz not null default now(),
    check (expires_at > created_at)
);
create index sessions_user_id_idx on identity.sessions (user_id);
