# venora-api

Backend for Venora. Read `../CLAUDE.md` first for the product, the rules that must always hold, and open questions. Reference docs are in `../docs/`.

## Stack

- Java 25, Spring Boot 4.2.1, Maven wrapper, base package `com.venora.api`.
- Installed: Web MVC, Validation, Actuator, Security, JPA (Hibernate 7), Flyway, PostgreSQL driver, springdoc OpenAPI. Tests: JUnit 5, AssertJ, MockMvcTester, ArchUnit.
- Scheduled jobs use Spring Scheduler (`@EnableScheduling`). Calendar push uses Server-Sent Events. No Redis.

## Database

- PostgreSQL 18 installed on the computer, `localhost:5432`, database `venora-db`. Do not use Docker or Testcontainers.
- Settings: `VENORA_DB_URL`, `VENORA_DB_USERNAME`, `VENORA_DB_PASSWORD`. Locally they come from `venora-api/.env` (ignored by Git, template in `.env.example`); real environment variables win. Run from `venora-api/` so the file is found.
- Never print, commit or ask for the password in chat.
- Migrations go in `src/main/resources/db/migration` as `V1__description.sql`. Hibernate only validates the schema. Never edit a migration that has been applied; add a new one.
- Put every table in its area's schema, never in `public`. See PostgreSQL schemas in `../docs/data-model.md`.
- Tests use the separate database `venora-db-test` (`VENORA_TEST_DB_URL` to change it) and roll back their data.
- The web app's browser tests start this API with the `e2e` profile (`application-e2e.properties`): port 8081, database `venora-db-e2e`, and a platform admin `admin@venora.test` with a test-only password. `config/E2eDatabaseReset` drops every schema and migrates again on each start, and refuses any database whose name does not end in `-e2e`. Because messages are log-only, the profile also keeps recent messages in memory (`messaging/application/RecordingChannel`), and the platform admin can read those sent to one address at `GET /api/v1/admin/e2e/messages?to=`, so a test can use a guest's verification code. Neither exists outside the `e2e` profile.

## Commands (Windows)

- Run: `.\mvnw.cmd spring-boot:run`, then check http://localhost:8080/actuator/health
- Test: `.\mvnw.cmd test`
- Build: `.\mvnw.cmd clean package`

## Code layout

- One package per module under `com.venora.api`: `identity`, `business`, `access`, `billing`, `venue`, `customer`, `booking`, `payment`, `messaging`, `reporting`, `play`, `platform`. Each has `domain` (entities and Spring Data repositories), `application` (transactional services, the module's public API) and `web` (controllers and request records).
- Another module may call only a module's `application` services. `ArchitectureTests` enforces this: `domain` classes are private to their module, and nothing depends on `web`.
- Reference other modules' rows by UUID, not JPA associations.
- `shared`: `BaseEntity` (UUIDv7 id, timestamps), `ApiException` (status + stable `code`), `Tokens` (random tokens and SHA-256 digests), `CurrentUser`, security config. Security keeps no servlet sessions (session management is off and the context lives in the request), so the CSRF token is not replaced on every request; `AuthController` drops it when a session starts or ends through the shared `CsrfTokenRepository` bean. `config/VenoraProperties` holds `venora.*` settings.
- More in `shared`: `Money` (centavos and basis points, half-up rounding), `FileStorage` and `UploadedFiles` (private files, type checked by content), `json.TimeJson` (local times as `HH:mm`; `24:00` is midnight at the end of the day and maps to `LocalTime.MAX`, which Hibernate binds directly so PostgreSQL stores `24:00`).
- Field errors are 400 `invalid_input` with an `errors` map (`ApiException.invalidField`). Other rule failures are 409 with a specific `code`.
- A setup step owned by another module implements `venue.application.SetupStep`.
- Booking writes that must not run twice take an `Idempotency-Key` through `platform.application.RequestKeys`. Events go through `Outbox.add` in the same transaction; `OutboxHandler` beans receive them afterward.
- Never catch an `ApiException` thrown by another `@Transactional` bean inside a transaction you want to commit: it marks the transaction for rollback. Use a non-throwing lookup (such as `BusinessAccess.find`).
- Enums: Java constants with `@EnumeratedValue private final String value = name().toLowerCase();`, stored as text with a check constraint.
- Append-only entities are `@Immutable`. Write history with `ActivityRecorder` inside the same transaction.
- Time comes from the injected `Clock`, never `Instant.now()` without it.
- Payments reach bookings only through `booking.application.BookingLifecycle` (lock, proof submitted, funds verified, proof rejected, balance changed). Booking publishes `BookingEvents` (Adjusted, Confirmed, Canceled, Expired) inside its transaction; the payment module's `@EventListener`s record adjustments and open refunds in the same transaction. `ReservationBalances` is implemented by `payment.application.Balances`.
- Subscription billing (`billing`): `InvoiceService` issues invoices (numbers under an advisory lock), `BillingPaymentService` takes owner submissions and platform-admin reviews, `SubscriptionLifecycle` moves states on their dates and issues renewals. `SubscriptionRules.effectiveState` is the time-aware state used by access checks. Never mix this with the `payment` module, which is guests paying venues.
- Reports (`reporting`): read-only SQL through `JdbcClient` across schemas, behind `BusinessAccess.requireRead(…, reports.view)`; dates in each branch's time zone. Add a report to `ReportService` and its CSV to `ReportExport`.
- Waiting list and repeat bookings (`booking.application`): `WaitlistService` (join, offers, accept through `HoldService.claim`, decline, the 20-second expiry and matching job) and `WaitlistOpenings` (an `OutboxHandler` that matches when a booking is canceled, expires or moves, or a closure ends). A live offer owns allocations (`Allocation.forOffer`), so it blocks like a hold. Matching locks every candidate resource in one sorted pass and must not throw, because it also runs inside the outbox dispatcher's transaction; use `BookingSpaces.findListed` and `AvailabilityService.check`/`isOpen`, which answer instead of throwing. `SeriesService` previews weekly dates with `AvailabilityService.check`, books the selected dates all-or-none, and changes "this and future" through `FrontDeskService.cancel(r, …)` and `doMove` inside one transaction.
- Release 2 operations: `Reminders` (24 hours ahead, once, marks `reminded_at`), `CheckInCodes` (`VENORA:<reference>`, read by `FrontDeskService.scan`), `ChangeRequestService` (a guest's proposed move; approval goes through `FrontDeskService.applyProposal`, which keeps the agreed price). Counted stock is `venue.application.StockService`: `take` runs inside the hold after the booking items are flushed (movements are written with SQL and point at them), `giveBack` runs on cancel and expiry and is safe to repeat. Detailed reports are `reporting.application.DetailedReports` (plan feature `advanced_analytics`); the audit trail is `ActivityHistory` (activity logs plus booking events, keyset pages).
- Release 3 (`customer`, `venue`, `reporting`, `play`): `CustomerDirectory` (search by keyset, profile, corrections, notes, merge: a duplicate points to the surviving record, which takes the contacts it lacked; `CustomerService.groupIds` and `surviving` give a guest's merged group), `MembershipService` (`bestFor` a date) and `VoucherService` (`usable` at quote time; `redeem` under the `voucher` advisory lock inside the hold; `markUsed`/`release`, driven by `booking.application.VoucherSync` on `BookingEvents.Confirmed`, `Canceled` and `Expired`). `QuoteService` adds discount lines after rental and extras when the quote names a guest (`contactCheckId` or staff `customerId`) or a `voucherCode`; `HoldService.claim` refuses another guest's quote and redeems the voucher. `venue.application.BrandingService` (custom branding gated by `custom_branding`, logo for every plan, served at `/venues/{slug}/logo`). `reporting.application.PlanChangePreview` (limits over and features lost before a plan change). `play.application.SplitService`: shares from the booking link; a venue share's proof goes through `PaymentService.submitShareProof`, and `PaymentEvents.AttemptReviewed` (published in the review transaction) confirms or rejects the contribution.
- Release 4, Venora Play (`play`): `PlayerProfileService` (the signed-in person's profile; `require()` for Play actions), `GameService` (create from a booking link, publish only on a confirmed booking, pause, close, cancel; discovery and the game view, with `me` for a player and `organizer` for the organizer), `RosterService` (join, leave, approve, decline, remove, attendance; places are joined plus offered under the game's row lock; `fill` offers freed places to the queue; `expireOffers()` is the job; lock the game before reading an offer or participant, using `findGameIdByOfferId`), `GamePayments` (a venue share's proof through `SplitService.venueProof`, an organizer share reported by the player and confirmed through `SplitService.organizerReceived`), `ContributionReturnService` (returns by the recipient: the organizer settles its own, staff open a venue refund through `RefundService.request`; `PaymentEvents.RefundSettled` moves the return with the refund) and `GameBookingChanges` (an `OutboxHandler`: `booking.moved` pauses, `booking.canceled` and `booking.expired` cancel the game and open returns). Player messages go to the account email through `PlayNotices` (`play.*` topics in `Templates`).
- Messages: `messaging.application.NotificationPlanner` (an `OutboxHandler`) plans notifications; `NotificationSender` delivers through `MessageChannel` (`LogChannel` for now). Add a topic's text in `Templates`. The live calendar is `booking.web.CalendarStream`, another `OutboxHandler`; its events carry ids and state only. The stream response carries `Cache-Control: no-transform` and `X-Accel-Buffering: no`; without them the web app's proxy gzips it and holds events back.

## Tests

- Extend `support/IntegrationTest`: full app, MockMvc, empty tables before each test, and a `MutableClock` starting at 2027-03-01T00:00Z (`clock.setManila("2027-03-05T16:00")`).
- Scheduled jobs are off in tests (`venora.jobs.enabled=false`); call them directly (`HoldExpiry.expireDue()`, `HoldExpiry.escalateOverdueReviews()`, `OutboxDispatcher.dispatchPending()`, `NotificationSender.sendDue()`, `SubscriptionLifecycle.run()`, `WaitlistService.expireOffers()`, `WaitlistService.offerOpenings()`, `Reminders.sendDue()`, `RosterService.expireOffers()`). A waiting-list offer's link is in the `waitlist.offered` outbox payload until it is sent.
- `readyVenue(slug, planCode)` makes the same venue on another plan (the waiting list and repeat bookings need `professional` or `business`; custom branding needs `business`). `customer/Release3AcceptanceTests` covers discounts, merging, branding, the downgrade preview, split payments and the Release 3 goal. `play/Release4AcceptanceTests` covers the Release 4 goal (a game filled on one booking), the queue and offers, a venue move and cancellation, and returns.
- The trial ends 14 days after the owner is approved. A test that books after 2027-03-15 must pay the first invoice (owner `POST /businesses/{id}/invoices`, submit a payment, platform admin approves).
- Sessions time out after 12 idle hours: after moving the clock by days, sign in again (`fixtures.signIn(email)`).
- `RecordingCodeSender` keeps the last guest code per destination (`codes.lastCode(email)`). `fixtures.guestHold(venue, date, start, minutes, email)` books like the public page.
- Use `TestApi` (`api.post(uri, body, session)`) and `Fixtures` (`person`, `signIn`, `platformAdmin`, `venue`, `staff`, `readyVenue`) to act like the web app. `readyVenue(slug)` is a published venue with Court A (06:00-24:00, ₱450, Friday 17:00-22:00 ₱600, 50% deposit).

## Conventions from the guide

- One application and one database, with separate modules for invitations, branch access, subscriptions, availability, bookings, payments and reports.
- Endpoints live under `/api/v1`.
- Schema changes go through Flyway migrations. Create tables as releases need them, not all 76 at once.
- Test pricing and booking races against a real PostgreSQL database, because the exclusion constraint cannot be tested with an in-memory one.
- A slot conflict returns HTTP 409 with alternatives. Invalid input returns field errors.
