-- A plan version fixes its price and limits. Change terms by adding a version.
create table billing.subscription_plans (
    id         uuid        primary key default uuidv7(),
    code       text        not null,
    version    integer     not null check (version > 0),
    name       text        not null,
    cycle      text        not null check (cycle in ('monthly')),
    price      bigint      not null check (price >= 0),
    currency   text        not null default 'PHP' check (currency ~ '^[A-Z]{3}$'),
    trial_days integer     not null check (trial_days >= 0),
    grace_days integer     not null check (grace_days >= 0),
    available  boolean     not null default true,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    unique (code, version, cycle)
);
comment on column billing.subscription_plans.price is 'Integer centavos';

create table billing.plan_features (
    id           uuid        primary key default uuidv7(),
    plan_id      uuid        not null references billing.subscription_plans (id),
    feature_code text        not null,
    enabled      boolean     not null,
    limit_value  integer     check (limit_value >= 0),
    created_at   timestamptz not null default now(),
    updated_at   timestamptz not null default now(),
    unique (plan_id, feature_code)
);
comment on column billing.plan_features.limit_value is 'Null means no limit';
