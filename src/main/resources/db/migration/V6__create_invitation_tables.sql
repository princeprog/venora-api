-- The inviter shares a copied link, one person claims it, and the inviter's side approves that person.
create table access.invitations (
    id                 uuid        primary key default uuidv7(),
    business_id        uuid        not null references business.businesses (id),
    role_id            uuid        not null,
    purpose            text        not null check (purpose in ('first_owner', 'ownership_transfer', 'staff')),
    status             text        not null default 'pending'
                                   check (status in ('pending', 'awaiting_approval', 'accepted', 'expired', 'revoked')),
    invitee_name       text        not null check (btrim(invitee_name) <> ''),
    email              text,
    token_digest       text        not null unique check (token_digest ~ '^[0-9a-f]{64}$'),
    sent_by            uuid        not null references identity.users (id),
    sent_at            timestamptz not null default now(),
    expires_at         timestamptz not null,
    claimed_by         uuid        references identity.users (id),
    claimed_at         timestamptz,
    decided_by         uuid        references identity.users (id),
    decided_at         timestamptz,
    accepted_member_id uuid,
    accepted_at        timestamptz,
    revoked_at         timestamptz,
    replaces_id        uuid        unique,
    created_at         timestamptz not null default now(),
    updated_at         timestamptz not null default now(),
    unique (business_id, id),
    foreign key (business_id, role_id) references access.roles (business_id, id),
    foreign key (business_id, accepted_member_id) references access.business_members (business_id, id),
    foreign key (business_id, replaces_id) references access.invitations (business_id, id),
    check (replaces_id <> id),
    check (expires_at > sent_at),
    check ((claimed_by is null) = (claimed_at is null)),
    check ((decided_by is null) = (decided_at is null)),
    check (decided_at is null or claimed_at is not null),
    check (status not in ('pending', 'expired') or claimed_at is null),
    check (status <> 'awaiting_approval' or (claimed_at is not null and decided_at is null)),
    check ((status = 'revoked') = (revoked_at is not null)),
    check ((status = 'accepted') = (accepted_at is not null)),
    check ((accepted_at is null) = (accepted_member_id is null)),
    check (status <> 'accepted' or decided_at is not null)
);
create index invitations_business_status_idx on access.invitations (business_id, status);
create index invitations_claimed_by_idx on access.invitations (claimed_by);
-- A business has at most one open owner link, so a new link must revoke the old one first.
create unique index invitations_one_open_owner_invite
    on access.invitations (business_id)
    where purpose in ('first_owner', 'ownership_transfer') and status in ('pending', 'awaiting_approval');

create table access.invitation_branches (
    id            uuid        primary key default uuidv7(),
    business_id   uuid        not null references business.businesses (id),
    invitation_id uuid        not null,
    branch_id     uuid        not null,
    created_at    timestamptz not null default now(),
    updated_at    timestamptz not null default now(),
    unique (invitation_id, branch_id),
    foreign key (business_id, invitation_id) references access.invitations (business_id, id),
    foreign key (business_id, branch_id) references business.branches (business_id, id)
);

create table access.invitation_events (
    id            uuid        primary key default uuidv7(),
    business_id   uuid        not null references business.businesses (id),
    invitation_id uuid        not null,
    actor_id      uuid        references identity.users (id),
    action        text        not null
                              check (action in ('created', 'claimed', 'approved', 'rejected', 'replaced', 'revoked', 'expired')),
    reason        text,
    occurred_at   timestamptz not null default now(),
    created_at    timestamptz not null default now(),
    updated_at    timestamptz not null default now(),
    foreign key (business_id, invitation_id) references access.invitations (business_id, id),
    check (action <> 'rejected' or (reason is not null and btrim(reason) <> ''))
);
create index invitation_events_invitation_idx on access.invitation_events (invitation_id, occurred_at);
create trigger invitation_events_append_only
    before update or delete on access.invitation_events
    for each row execute function platform.reject_history_change();

create table access.ownership_transfers (
    id               uuid        primary key default uuidv7(),
    business_id      uuid        not null references business.businesses (id),
    invitation_id    uuid        not null unique,
    former_member_id uuid        not null,
    verified_by      uuid        not null references identity.users (id),
    verified_at      timestamptz not null,
    completed_at     timestamptz,
    outcome          text        not null default 'pending' check (outcome in ('pending', 'completed', 'canceled')),
    created_at       timestamptz not null default now(),
    updated_at       timestamptz not null default now(),
    foreign key (business_id, invitation_id) references access.invitations (business_id, id),
    foreign key (business_id, former_member_id) references access.business_members (business_id, id),
    check ((outcome = 'completed') = (completed_at is not null))
);
