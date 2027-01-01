-- Release 2 operations: booking reminders, consumable stock, guest change requests and the refund report.

-- Set once when the day-before reminder is written to the outbox.
alter table booking.reservations add column reminded_at timestamptz;
create index reservations_reminder_idx on booking.reservations (starts_at)
    where state = 'confirmed' and reminded_at is null;

-- Stock of a consumable extra. Null means the venue does not count it. Never below zero.
alter table venue.additional_services
    add column stock_on_hand integer check (stock_on_hand >= 0);
alter table venue.additional_services
    add constraint additional_services_stock_consumable check (stock_on_hand is null or kind = 'consumable');
comment on column venue.additional_services.stock_on_hand is 'Units left; changed only together with a stock_movements row';

-- Every change to a counted stock: restocks and counts by staff, sales on booking, returns when a booking ends unused.
create table venue.stock_movements (
    id             uuid        primary key default uuidv7(),
    business_id    uuid        not null references business.businesses (id),
    service_id     uuid        not null,
    reservation_id uuid,
    item_id        uuid,
    actor_id       uuid        references identity.users (id),
    quantity_delta integer     not null check (quantity_delta <> 0),
    reason         text        not null check (reason in ('restock', 'count', 'sale', 'return')),
    note           text,
    occurred_at    timestamptz not null,
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now(),
    foreign key (business_id, service_id) references venue.additional_services (business_id, id),
    foreign key (business_id, reservation_id) references booking.reservations (business_id, id),
    foreign key (business_id, item_id) references booking.reservation_items (business_id, id),
    check ((reason in ('sale', 'return')) = (reservation_id is not null)),
    check (reason <> 'sale' or quantity_delta < 0),
    check (reason <> 'return' or quantity_delta > 0),
    check (reason <> 'restock' or quantity_delta > 0)
);
create index stock_movements_service_idx on venue.stock_movements (service_id, occurred_at);
create index stock_movements_reservation_idx on venue.stock_movements (reservation_id) where reservation_id is not null;
create trigger stock_movements_append_only
    before update or delete on venue.stock_movements
    for each row execute function platform.reject_history_change();

-- A guest's request to move a booking is a proposed change until staff approve or decline it.
alter table booking.reservation_changes add column decision_note text;
create unique index reservation_changes_one_proposal_uq on booking.reservation_changes (reservation_id)
    where state = 'proposed';
alter table booking.reservation_changes
    add constraint reservation_changes_proposal_quote check (state <> 'proposed' or proposed_quote_id is not null);

-- When a refund was requested, from the application clock; reports filter on it.
alter table payment.refunds add column requested_at timestamptz;
update payment.refunds set requested_at = created_at;
alter table payment.refunds alter column requested_at set not null;
create index refunds_requested_idx on payment.refunds (business_id, requested_at);
