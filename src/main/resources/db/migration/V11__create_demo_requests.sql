-- A demo request is a lead. It never creates a business or grants access by itself.
create table business.demo_requests (
    id            uuid        primary key default uuidv7(),
    converted_id  uuid        unique references business.businesses (id),
    venue_name    text        not null check (btrim(venue_name) <> ''),
    contact_name  text        not null check (btrim(contact_name) <> ''),
    email         text        not null,
    phone         text,
    status        text        not null default 'new' check (status in ('new', 'contacted', 'converted', 'declined')),
    note          text,
    decided_by    uuid        references identity.users (id),
    decided_at    timestamptz,
    decline_reason text,
    created_at    timestamptz not null default now(),
    updated_at    timestamptz not null default now(),
    check ((status = 'converted') = (converted_id is not null)),
    check (status <> 'declined' or (decline_reason is not null and btrim(decline_reason) <> ''))
);
create index demo_requests_status_idx on business.demo_requests (status, created_at desc);
