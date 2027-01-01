-- Venora Play (Release 4): player profiles, public games on confirmed bookings, rosters with a player queue and
-- offers, and returns of contributions. A game never creates a second reservation and never grants venue access.

create table play.player_profiles (
    id           uuid        primary key default uuidv7(),
    user_id      uuid        not null unique references identity.users (id),
    display_name text        not null check (btrim(display_name) <> '' and length(display_name) <= 60),
    skill        text        check (skill in ('beginner', 'intermediate', 'advanced')),
    sports       jsonb       not null default '[]'::jsonb check (jsonb_typeof(sports) = 'array'),
    home_city    text        check (length(home_city) <= 80),
    created_at   timestamptz not null default now(),
    updated_at   timestamptz not null default now()
);

create table play.games (
    id              uuid        primary key default uuidv7(),
    business_id     uuid        not null references business.businesses (id),
    reservation_id  uuid        not null,
    organizer_id    uuid        not null references play.player_profiles (id),
    sport           text        not null check (btrim(sport) <> '' and length(sport) <= 40),
    level           text        not null check (level in ('all', 'beginner', 'intermediate', 'advanced')),
    limit_count     integer     not null check (limit_count between 1 and 100),
    -- {"joining": "open" | "approval", "text": "..."}: how players get a place, and the organizer's terms.
    rules           jsonb       not null check (rules ->> 'joining' in ('open', 'approval')),
    share           bigint      not null check (share >= 0),
    recipient       text        not null check (recipient in ('venue', 'organizer')),
    state           text        not null check (state in ('draft', 'open', 'paused', 'closed', 'canceled')),
    published_at    timestamptz,
    state_reason    text        check (length(state_reason) <= 500),
    created_at      timestamptz not null default now(),
    updated_at      timestamptz not null default now(),
    unique (business_id, id),
    foreign key (business_id, reservation_id) references booking.reservations (business_id, id),
    check (state = 'draft' or published_at is not null)
);
-- One game per booking; a canceled game frees the booking for another.
create unique index games_reservation_live_uq on play.games (reservation_id) where state <> 'canceled';
create index games_open_idx on play.games (published_at) where state = 'open';
create index games_organizer_idx on play.games (organizer_id);

create table play.game_participants (
    id           uuid        primary key default uuidv7(),
    business_id  uuid        not null references business.businesses (id),
    game_id      uuid        not null,
    player_id    uuid        not null references play.player_profiles (id),
    state        text        not null check (state in ('requested', 'joined', 'waiting', 'offered', 'left',
                                                       'removed', 'declined', 'lapsed')),
    requested_at timestamptz not null,
    joined_at    timestamptz,
    exited_at    timestamptz,
    exit_reason  text        check (length(exit_reason) <= 500),
    attended     boolean,
    share_due    bigint      not null check (share_due >= 0),
    created_at   timestamptz not null default now(),
    updated_at   timestamptz not null default now(),
    unique (game_id, player_id),
    unique (business_id, id),
    foreign key (business_id, game_id) references play.games (business_id, id),
    check (state <> 'joined' or joined_at is not null)
);
create index game_participants_game_idx on play.game_participants (game_id, state, requested_at);
create index game_participants_player_idx on play.game_participants (player_id);

create table play.player_offers (
    id             uuid        primary key default uuidv7(),
    business_id    uuid        not null references business.businesses (id),
    participant_id uuid        not null,
    state          text        not null check (state in ('live', 'accepted', 'declined', 'expired', 'withdrawn')),
    sent_at        timestamptz not null,
    expires_at     timestamptz not null,
    answered_at    timestamptz,
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now(),
    foreign key (business_id, participant_id) references play.game_participants (business_id, id),
    check (expires_at > sent_at),
    check ((state = 'live') = (answered_at is null))
);
create unique index player_offers_live_uq on play.player_offers (participant_id) where state = 'live';
create index player_offers_due_idx on play.player_offers (expires_at) where state = 'live';

alter table play.split_shares
    add foreign key (business_id, participant_id) references play.game_participants (business_id, id);
create index split_shares_participant_idx on play.split_shares (participant_id) where participant_id is not null;

create table play.contribution_returns (
    id              uuid        primary key default uuidv7(),
    business_id     uuid        not null references business.businesses (id),
    contribution_id uuid        not null,
    refund_id       uuid        unique,
    amount          bigint      not null check (amount > 0),
    reason          text        not null check (btrim(reason) <> '' and length(reason) <= 500),
    recipient_ref   text        check (length(recipient_ref) <= 100),
    status          text        not null check (status in ('requested', 'refunding', 'completed', 'declined')),
    decision_note   text        check (length(decision_note) <= 500),
    requested_by    uuid        references identity.users (id),
    processed_at    timestamptz,
    created_at      timestamptz not null default now(),
    updated_at      timestamptz not null default now(),
    foreign key (business_id, contribution_id) references play.contributions (business_id, id),
    foreign key (business_id, refund_id) references payment.refunds (business_id, id),
    -- A venue contribution goes back only through a venue refund of its payment.
    check (status <> 'refunding' or refund_id is not null),
    check ((status in ('completed', 'declined')) = (processed_at is not null))
);
-- At most one live or finished return per contribution; a declined one can be asked again.
create unique index contribution_returns_live_uq on play.contribution_returns (contribution_id)
    where status <> 'declined';
