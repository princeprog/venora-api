# venora-api

Spring Boot backend for Venora, a venue booking and management platform for sports facilities in the Philippines.

## Requirements

- Java 25 or newer
- PostgreSQL 18 with two empty databases: `venora-db` (development) and `venora-db-test` (tests)

## Setup

1. Copy `.env.example` to `.env` and fill in the database password. To create the first platform admin, also set `VENORA_ADMIN_EMAIL` and `VENORA_ADMIN_PASSWORD`, start once, then remove the password.
2. Run `.\mvnw.cmd spring-boot:run` (Windows) or `./mvnw spring-boot:run`. Flyway creates the schema on startup.
3. Check http://localhost:8080/actuator/health. The OpenAPI description is at http://localhost:8080/v3/api-docs.

## Tests

`.\mvnw.cmd verify` runs every test against `venora-db-test`. Tests empty its tables before each test.

See `AGENTS.md` for conventions.
