-- The business pays Venora: invoices, frozen lines, manually verified payments and their proofs.
-- Kept apart from rental payments (payment schema), which are guests paying venues.

create table billing.subscription_invoices (
    id              uuid        primary key default uuidv7(),
    business_id     uuid        not null references business.businesses (id),
    subscription_id uuid        not null,
    plan_id         uuid        not null references billing.subscription_plans (id),
    seq             bigint      not null unique,
    number          text        not null unique,
    kind            text        not null check (kind in ('first', 'renewal')),
    period_start    date        not null,
    period_end      date        not null,
    issued_at       timestamptz not null,
    due_at          timestamptz not null,
    currency        text        not null default 'PHP' check (currency = 'PHP'),
    total           bigint      not null check (total >= 0),
    state           text        not null check (state in ('open', 'paid', 'void')),
    paid_at         timestamptz,
    void_reason     text,
    created_at      timestamptz not null default now(),
    updated_at      timestamptz not null default now(),
    unique (business_id, id),
    foreign key (business_id, subscription_id) references billing.subscriptions (business_id, id),
    check (period_end > period_start),
    check ((state = 'paid') = (paid_at is not null)),
    check (state <> 'void' or (void_reason is not null and btrim(void_reason) <> ''))
);
-- At most one unpaid invoice per subscription.
create unique index subscription_invoices_one_open on billing.subscription_invoices (subscription_id) where state = 'open';
-- One live invoice per term; a voided one may be reissued for the same period.
create unique index subscription_invoices_period_uq on billing.subscription_invoices (subscription_id, period_start)
    where state <> 'void';
create index subscription_invoices_business_idx on billing.subscription_invoices (business_id, issued_at desc);

create table billing.subscription_lines (
    id          uuid        primary key default uuidv7(),
    business_id uuid        not null references business.businesses (id),
    invoice_id  uuid        not null,
    plan_id     uuid        references billing.subscription_plans (id),
    description text        not null check (btrim(description) <> ''),
    quantity    integer     not null check (quantity > 0),
    unit_price  bigint      not null,
    amount      bigint      not null,
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now(),
    foreign key (business_id, invoice_id) references billing.subscription_invoices (business_id, id),
    check (amount = quantity * unit_price)
);

create table billing.subscription_payments (
    id           uuid        primary key default uuidv7(),
    business_id  uuid        not null references business.businesses (id),
    invoice_id   uuid        not null,
    submitted_by uuid        references identity.users (id),
    verified_by  uuid        references identity.users (id),
    method       text        not null check (method in ('gcash', 'maya', 'bank_transfer')),
    reference    text        not null check (btrim(reference) <> ''),
    amount       bigint      not null check (amount > 0),
    state        text        not null check (state in ('submitted', 'approved', 'rejected')),
    submitted_at timestamptz not null,
    reviewed_at  timestamptz,
    receipt_seq  bigint      unique,
    receipt_no   text        unique,
    reason       text,
    created_at   timestamptz not null default now(),
    updated_at   timestamptz not null default now(),
    unique (business_id, id),
    foreign key (business_id, invoice_id) references billing.subscription_invoices (business_id, id),
    check (state = 'submitted' or reviewed_at is not null),
    check (state <> 'rejected' or (reason is not null and btrim(reason) <> '')),
    check ((state = 'approved') = (receipt_no is not null))
);
comment on table billing.subscription_payments is 'Subscription payments to Venora. A reference is used once across all businesses.';
create unique index subscription_payments_reference_uq on billing.subscription_payments (method, lower(reference))
    where state <> 'rejected';
create index subscription_payments_queue_idx on billing.subscription_payments (submitted_at) where state = 'submitted';

create table billing.billing_proofs (
    id                      uuid        primary key default uuidv7(),
    business_id             uuid        not null references business.businesses (id),
    subscription_payment_id uuid        not null,
    object_key              text        not null,
    mime_type               text        not null check (mime_type in ('image/jpeg', 'image/png', 'image/webp', 'application/pdf')),
    uploaded_at             timestamptz not null,
    created_at              timestamptz not null default now(),
    updated_at              timestamptz not null default now(),
    foreign key (business_id, subscription_payment_id) references billing.subscription_payments (business_id, id)
);
