create table billing.subscriptions (
    id          uuid        primary key default uuidv7(),
    business_id uuid        not null references business.businesses (id),
    plan_id     uuid        not null references billing.subscription_plans (id),
    state       text        not null
                            check (state in ('trialing', 'active', 'past_due', 'canceled', 'expired', 'suspended')),
    trial_start timestamptz,
    trial_end   timestamptz,
    term_start  timestamptz,
    term_end    timestamptz,
    grace_end   timestamptz,
    cancel_at   timestamptz,
    closed_at   timestamptz,
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now(),
    unique (business_id, id),
    check ((trial_start is null) = (trial_end is null)),
    check (trial_end > trial_start),
    check ((term_start is null) = (term_end is null)),
    check (term_end > term_start),
    check (state <> 'trialing' or trial_start is not null)
);
-- One current subscription per business. Approving an owner twice cannot open a second one.
create unique index subscriptions_one_open_per_business
    on billing.subscriptions (business_id) where closed_at is null;

create table billing.subscription_events (
    id              uuid        primary key default uuidv7(),
    business_id     uuid        not null references business.businesses (id),
    subscription_id uuid        not null,
    actor_id        uuid        references identity.users (id),
    plan_id         uuid        references billing.subscription_plans (id),
    from_state      text        check (from_state in ('trialing', 'active', 'past_due', 'canceled', 'expired', 'suspended')),
    to_state        text        not null
                                check (to_state in ('trialing', 'active', 'past_due', 'canceled', 'expired', 'suspended')),
    reason          text,
    effective_at    timestamptz not null,
    details         jsonb       not null default '{}',
    created_at      timestamptz not null default now(),
    updated_at      timestamptz not null default now(),
    foreign key (business_id, subscription_id) references billing.subscriptions (business_id, id),
    check (to_state <> 'suspended' or (reason is not null and btrim(reason) <> ''))
);
create index subscription_events_subscription_idx on billing.subscription_events (subscription_id, effective_at);
create trigger subscription_events_append_only
    before update or delete on billing.subscription_events
    for each row execute function platform.reject_history_change();
