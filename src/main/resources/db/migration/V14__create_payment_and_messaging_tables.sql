-- Rental payments (guest pays venue), front desk records and messages. Subscription billing stays in billing.

create schema payment;
comment on schema payment is 'Rental payments from guests to venues: attempts, proofs, payments, refunds, adjustments, shifts';

create schema messaging;
comment on schema messaging is 'Notifications planned from outbox events and their delivery attempts';

alter table booking.reservations add column review_escalated_at timestamptz;

-- Guests verify their original contact before changing a booking.
alter table booking.contact_checks drop constraint contact_checks_purpose_check;
alter table booking.contact_checks add constraint contact_checks_purpose_check
    check (purpose in ('booking', 'link_recovery', 'change'));
comment on column booking.reservations.review_escalated_at is 'When an overdue proof review was raised to managers';

create table payment.register_shifts (
    id           uuid        primary key default uuidv7(),
    business_id  uuid        not null references business.businesses (id),
    branch_id    uuid        not null,
    opened_by    uuid        not null,
    closed_by    uuid,
    opened_at    timestamptz not null,
    closed_at    timestamptz,
    opening_cash bigint      not null check (opening_cash >= 0),
    status       text        not null check (status in ('open', 'closed')),
    created_at   timestamptz not null default now(),
    updated_at   timestamptz not null default now(),
    unique (business_id, id),
    foreign key (business_id, branch_id) references business.branches (business_id, id),
    foreign key (business_id, opened_by) references access.business_members (business_id, id),
    foreign key (business_id, closed_by) references access.business_members (business_id, id),
    check ((status = 'closed') = (closed_at is not null))
);
create unique index register_shifts_one_open_idx on payment.register_shifts (branch_id, opened_by) where status = 'open';

create table payment.shift_totals (
    id          uuid        primary key default uuidv7(),
    business_id uuid        not null references business.businesses (id),
    shift_id    uuid        not null,
    method      text        not null check (method in ('cash', 'gcash', 'maya', 'bank_transfer')),
    expected    bigint      not null,
    counted     bigint      not null,
    notes       text,
    reviewed_by uuid,
    reviewed_at timestamptz,
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now(),
    unique (shift_id, method),
    foreign key (business_id, shift_id) references payment.register_shifts (business_id, id),
    foreign key (business_id, reviewed_by) references access.business_members (business_id, id),
    check (counted = expected or notes is not null)
);

create table payment.payment_attempts (
    id             uuid        primary key default uuidv7(),
    business_id    uuid        not null references business.businesses (id),
    branch_id      uuid        not null,
    reservation_id uuid        not null,
    payer_id       uuid,
    reviewer_id    uuid,
    method         text        not null check (method in ('cash', 'gcash', 'maya', 'bank_transfer')),
    reference      text,
    amount         bigint      not null check (amount > 0),
    state          text        not null check (state in ('submitted', 'approved', 'rejected')),
    late           boolean     not null default false,
    submitted_at   timestamptz not null,
    reviewed_at    timestamptz,
    reason         text,
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now(),
    unique (business_id, id),
    foreign key (business_id, branch_id) references business.branches (business_id, id),
    foreign key (business_id, reservation_id) references booking.reservations (business_id, id),
    foreign key (business_id, payer_id) references customer.customers (business_id, id),
    foreign key (business_id, reviewer_id) references access.business_members (business_id, id),
    check (state = 'submitted' or reviewed_at is not null),
    check (state <> 'rejected' or reason is not null)
);
comment on column payment.payment_attempts.late is 'Arrived after the hold ended; reviewed for reconciliation, never reclaims the slot';
create unique index payment_attempts_reference_uq on payment.payment_attempts (business_id, method, lower(reference))
    where reference is not null and state <> 'rejected';
create index payment_attempts_reservation_idx on payment.payment_attempts (reservation_id);
create index payment_attempts_queue_idx on payment.payment_attempts (business_id, branch_id, submitted_at) where state = 'submitted';

create table payment.payment_proofs (
    id          uuid        primary key default uuidv7(),
    business_id uuid        not null references business.businesses (id),
    attempt_id  uuid        not null,
    object_key  text        not null,
    mime_type   text        not null check (mime_type in ('image/jpeg', 'image/png', 'image/webp', 'application/pdf')),
    uploaded_at timestamptz not null,
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now(),
    unique (business_id, id),
    foreign key (business_id, attempt_id) references payment.payment_attempts (business_id, id)
);

create table payment.payments (
    id             uuid        primary key default uuidv7(),
    business_id    uuid        not null references business.businesses (id),
    branch_id      uuid        not null,
    attempt_id     uuid        not null unique,
    reservation_id uuid        not null,
    shift_id       uuid,
    method         text        not null check (method in ('cash', 'gcash', 'maya', 'bank_transfer')),
    amount         bigint      not null check (amount > 0),
    currency       text        not null default 'PHP' check (currency = 'PHP'),
    received_at    timestamptz not null,
    receipt_seq    bigint      not null,
    receipt_no     text        not null,
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now(),
    unique (business_id, id),
    foreign key (business_id, branch_id) references business.branches (business_id, id),
    unique (business_id, receipt_seq),
    unique (business_id, receipt_no),
    foreign key (business_id, attempt_id) references payment.payment_attempts (business_id, id),
    foreign key (business_id, reservation_id) references booking.reservations (business_id, id),
    foreign key (business_id, shift_id) references payment.register_shifts (business_id, id)
);
create index payments_reservation_idx on payment.payments (reservation_id);
create index payments_received_idx on payment.payments (business_id, branch_id, received_at);
create index payments_shift_idx on payment.payments (shift_id) where shift_id is not null;

create table payment.receipts (
    id          uuid        primary key default uuidv7(),
    business_id uuid        not null references business.businesses (id),
    payment_id  uuid        not null unique,
    snapshot    jsonb       not null,
    issued_at   timestamptz not null,
    sent_at     timestamptz,
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now(),
    foreign key (business_id, payment_id) references payment.payments (business_id, id)
);

create table payment.refunds (
    id             uuid        primary key default uuidv7(),
    business_id    uuid        not null references business.businesses (id),
    branch_id      uuid        not null,
    payment_id     uuid        not null,
    reservation_id uuid        not null,
    requested_by   uuid        references identity.users (id),
    approver_id    uuid,
    shift_id       uuid,
    amount         bigint      not null check (amount > 0),
    recipient_ref  text        not null,
    reason         text        not null check (btrim(reason) <> ''),
    state          text        not null check (state in ('pending', 'approved', 'completed', 'failed', 'rejected')),
    reference      text,
    decision_note  text,
    approved_at    timestamptz,
    processed_at   timestamptz,
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now(),
    unique (business_id, id),
    foreign key (business_id, branch_id) references business.branches (business_id, id),
    foreign key (business_id, payment_id) references payment.payments (business_id, id),
    foreign key (business_id, reservation_id) references booking.reservations (business_id, id),
    foreign key (business_id, approver_id) references access.business_members (business_id, id),
    foreign key (business_id, shift_id) references payment.register_shifts (business_id, id),
    check (state <> 'completed' or processed_at is not null)
);
create index refunds_payment_idx on payment.refunds (payment_id);
create index refunds_reservation_idx on payment.refunds (reservation_id);
create index refunds_queue_idx on payment.refunds (business_id, branch_id, created_at) where state in ('pending', 'approved', 'failed');

create table booking.reservation_changes (
    id                uuid        primary key default uuidv7(),
    business_id       uuid        not null references business.businesses (id),
    reservation_id    uuid        not null,
    proposed_quote_id uuid,
    requested_by      uuid        references identity.users (id),
    reviewed_by       uuid,
    kind              text        not null check (kind in ('move', 'extend', 'cancel')),
    before            jsonb       not null,
    after             jsonb       not null,
    difference        bigint      not null default 0,
    reason            text,
    state             text        not null check (state in ('proposed', 'applied', 'rejected', 'failed')),
    consent_at        timestamptz,
    decided_at        timestamptz,
    created_at        timestamptz not null default now(),
    updated_at        timestamptz not null default now(),
    unique (business_id, id),
    foreign key (business_id, reservation_id) references booking.reservations (business_id, id),
    foreign key (business_id, proposed_quote_id) references booking.quotes (business_id, id),
    foreign key (business_id, reviewed_by) references access.business_members (business_id, id),
    check (difference = 0 or consent_at is not null or state <> 'applied')
);
create index reservation_changes_reservation_idx on booking.reservation_changes (reservation_id);

create table payment.adjustments (
    id             uuid        primary key default uuidv7(),
    business_id    uuid        not null references business.businesses (id),
    reservation_id uuid        not null,
    approved_by    uuid        references identity.users (id),
    change_id      uuid,
    amount         bigint      not null check (amount <> 0),
    reason         text        not null check (btrim(reason) <> ''),
    kind           text        not null check (kind in ('reprice', 'extra_time', 'extra', 'discount', 'cancellation',
                                                        'fee', 'correction')),
    posted_at      timestamptz not null,
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now(),
    foreign key (business_id, reservation_id) references booking.reservations (business_id, id),
    foreign key (business_id, change_id) references booking.reservation_changes (business_id, id)
);
create unique index adjustments_one_per_change_idx on payment.adjustments (change_id, kind) where change_id is not null;
create index adjustments_reservation_idx on payment.adjustments (reservation_id);

create table booking.check_ins (
    id             uuid        primary key default uuidv7(),
    business_id    uuid        not null references business.businesses (id),
    reservation_id uuid        not null unique,
    member_id      uuid        not null,
    in_at          timestamptz not null,
    out_at         timestamptz,
    method         text        not null check (method in ('desk', 'qr')),
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now(),
    foreign key (business_id, reservation_id) references booking.reservations (business_id, id),
    foreign key (business_id, member_id) references access.business_members (business_id, id),
    check (out_at is null or out_at >= in_at)
);

create table messaging.notifications (
    id             uuid        primary key default uuidv7(),
    business_id    uuid        not null references business.businesses (id),
    event_id       uuid        not null references platform.outbox_events (id),
    invitation_id  uuid,
    reservation_id uuid,
    recipient_id   uuid        references identity.users (id),
    channel        text        not null check (channel in ('email', 'sms')),
    destination    text        not null,
    template       text        not null,
    subject        text        not null,
    body           text        not null,
    state          text        not null check (state in ('pending', 'sent', 'failed')),
    attempts       integer     not null default 0,
    send_after     timestamptz not null,
    sent_at        timestamptz,
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now(),
    unique (business_id, id),
    unique (event_id, template, destination),
    foreign key (business_id, invitation_id) references access.invitations (business_id, id),
    foreign key (business_id, reservation_id) references booking.reservations (business_id, id)
);
create index notifications_due_idx on messaging.notifications (send_after) where state = 'pending';
create index notifications_business_idx on messaging.notifications (business_id, created_at);

create table messaging.delivery_attempts (
    id              uuid        primary key default uuidv7(),
    business_id     uuid        not null references business.businesses (id),
    notification_id uuid        not null,
    attempt_no      integer     not null check (attempt_no >= 1),
    provider_ref    text,
    sent_at         timestamptz,
    error           text,
    state           text        not null check (state in ('sent', 'failed')),
    created_at      timestamptz not null default now(),
    updated_at      timestamptz not null default now(),
    unique (notification_id, attempt_no),
    foreign key (business_id, notification_id) references messaging.notifications (business_id, id)
);
