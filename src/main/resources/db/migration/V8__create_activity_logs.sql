-- business_id is null for platform actions. case_id arrives with the support_cases table.
create table platform.activity_logs (
    id           uuid        primary key default uuidv7(),
    business_id  uuid        references business.businesses (id),
    actor_id     uuid        references identity.users (id),
    action       text        not null,
    subject_kind text        not null,
    subject_id   uuid        not null,
    before       jsonb,
    after        jsonb,
    reason       text,
    occurred_at  timestamptz not null default now(),
    created_at   timestamptz not null default now(),
    updated_at   timestamptz not null default now()
);
create index activity_logs_business_idx on platform.activity_logs (business_id, occurred_at desc);
create index activity_logs_subject_idx on platform.activity_logs (subject_kind, subject_id);
create trigger activity_logs_append_only
    before update or delete on platform.activity_logs
    for each row execute function platform.reject_history_change();
