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

## Commands (Windows)

- Run: `.\mvnw.cmd spring-boot:run`, then check http://localhost:8080/actuator/health
- Test: `.\mvnw.cmd test`
- Build: `.\mvnw.cmd clean package`

## Code layout

- One package per module under `com.venora.api`: `identity`, `business`, `access`, `billing`, `venue`, `customer`, `booking`, `payment`, `messaging`, `reporting`, `play`, `platform`. Each has `domain` (entities and Spring Data repositories), `application` (transactional services, the module's public API) and `web` (controllers and request records).
- Another module may call only a module's `application` services. `ArchitectureTests` enforces this: `domain` classes are private to their module, and nothing depends on `web`.
- Reference other modules' rows by UUID, not JPA associations.
- `shared`: `BaseEntity` (UUIDv7 id, timestamps), `ApiException` (status + stable `code`), `Tokens` (random tokens and SHA-256 digests), `CurrentUser`, security config. `config/VenoraProperties` holds `venora.*` settings.
- More in `shared`: `Money` (centavos and basis points, half-up rounding), `FileStorage` and `UploadedFiles` (private files, type checked by content), `json.TimeJson` (local times as `HH:mm`; `24:00` is midnight at the end of the day and maps to `LocalTime.MAX`, which Hibernate binds directly so PostgreSQL stores `24:00`).
- Field errors are 400 `invalid_input` with an `errors` map (`ApiException.invalidField`). Other rule failures are 409 with a specific `code`.
- A setup step owned by another module implements `venue.application.SetupStep`.
- Booking writes that must not run twice take an `Idempotency-Key` through `platform.application.RequestKeys`. Events go through `Outbox.add` in the same transaction; `OutboxHandler` beans receive them afterward.
- Never catch an `ApiException` thrown by another `@Transactional` bean inside a transaction you want to commit: it marks the transaction for rollback. Use a non-throwing lookup (such as `BusinessAccess.find`).
- Enums: Java constants with `@EnumeratedValue private final String value = name().toLowerCase();`, stored as text with a check constraint.
- Append-only entities are `@Immutable`. Write history with `ActivityRecorder` inside the same transaction.
- Time comes from the injected `Clock`, never `Instant.now()` without it.
- Payments reach bookings only through `booking.application.BookingLifecycle` (lock, proof submitted, funds verified, proof rejected, balance changed). Booking publishes `BookingEvents` (Adjusted, Canceled, Expired) inside its transaction; the payment module's `@EventListener`s record adjustments and open refunds in the same transaction. `ReservationBalances` is implemented by `payment.application.Balances`.
- Messages: `messaging.application.NotificationPlanner` (an `OutboxHandler`) plans notifications; `NotificationSender` delivers through `MessageChannel` (`LogChannel` for now). Add a topic's text in `Templates`. The live calendar is `booking.web.CalendarStream`, another `OutboxHandler`; its events carry ids and state only.

## Tests

- Extend `support/IntegrationTest`: full app, MockMvc, empty tables before each test, and a `MutableClock` starting at 2027-03-01T00:00Z (`clock.setManila("2027-03-05T16:00")`).
- Scheduled jobs are off in tests (`venora.jobs.enabled=false`); call them directly (`HoldExpiry.expireDue()`, `HoldExpiry.escalateOverdueReviews()`, `OutboxDispatcher.dispatchPending()`, `NotificationSender.sendDue()`).
- Sessions time out after 12 idle hours: after moving the clock by days, sign in again (`fixtures.signIn(email)`).
- `RecordingCodeSender` keeps the last guest code per destination (`codes.lastCode(email)`). `fixtures.guestHold(venue, date, start, minutes, email)` books like the public page.
- Use `TestApi` (`api.post(uri, body, session)`) and `Fixtures` (`person`, `signIn`, `platformAdmin`, `venue`, `staff`, `readyVenue`) to act like the web app. `readyVenue(slug)` is a published venue with Court A (06:00-24:00, ₱450, Friday 17:00-22:00 ₱600, 50% deposit).

## Conventions from the guide

- One application and one database, with separate modules for invitations, branch access, subscriptions, availability, bookings, payments and reports.
- Endpoints live under `/api/v1`.
- Schema changes go through Flyway migrations. Create tables as releases need them, not all 76 at once.
- Test pricing and booking races against a real PostgreSQL database, because the exclusion constraint cannot be tested with an in-memory one.
- A slot conflict returns HTTP 409 with alternatives. Invalid input returns field errors.
