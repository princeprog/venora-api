-- One schema per area. Nothing of Venora's goes in "public".
-- Later areas (venue, customer, booking, payment, messaging, play) get their schema with their first table.
create schema identity;
create schema billing;
create schema business;
create schema access;
create schema platform;

comment on schema identity is 'User accounts, passwords and sign-in sessions';
comment on schema billing is 'What a business pays Venora: plans and subscriptions. Never guest rental payments';
comment on schema business is 'Businesses and their branches';
comment on schema access is 'Roles, permissions, memberships and invitations';
comment on schema platform is 'Audit history and other shared records';

-- Attached to history tables so past records cannot be edited or removed.
create function platform.reject_history_change() returns trigger
language plpgsql as $$
begin
    raise exception '%.% is append-only', tg_table_schema, tg_table_name
        using errcode = 'restrict_violation';
end;
$$;
