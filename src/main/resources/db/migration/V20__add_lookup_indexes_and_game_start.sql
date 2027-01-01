-- Hardening (A11): indexes for lookups the services make, and a game's start kept on the game so discovery reads
-- only games still ahead.

-- Venora Play discovery lists open games soonest first. The game keeps its booking's start, updated when the venue
-- moves the booking (GameBookingChanges on booking.moved), so the list comes from one index range scan instead of
-- every open game ever published.
alter table play.games add column starts_at timestamptz;
update play.games g set starts_at = r.starts_at from booking.reservations r where r.id = g.reservation_id;
alter table play.games alter column starts_at set not null;
drop index play.games_open_idx;
create index games_open_start_idx on play.games (starts_at) where state = 'open';

-- The activity history pages through a business's booking events, newest first, beside its activity logs.
create index reservation_events_business_time_idx on booking.reservation_events (business_id, event_time desc, id desc);

-- Children read by their parent: proofs of a payment attempt, a shift's refunds, an invoice's lines and payments,
-- and proofs of a subscription payment.
create index payment_proofs_attempt_idx on payment.payment_proofs (attempt_id);
create index refunds_shift_idx on payment.refunds (shift_id) where shift_id is not null;
create index subscription_lines_invoice_idx on billing.subscription_lines (invoice_id);
create index subscription_payments_invoice_idx on billing.subscription_payments (invoice_id);
create index billing_proofs_payment_idx on billing.billing_proofs (subscription_payment_id);
