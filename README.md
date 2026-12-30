# Korean Pathway CRM

<p align="center">
  <strong>A backend CRM for a Korean study-abroad consulting center.</strong><br>
  Lead intake, customer lifecycle, authorization, webhook processing and operational workflows.
</p>

<p align="center">
  <img alt="Java" src="https://img.shields.io/badge/Java-17-ED8B00?style=flat-square&logo=openjdk">
  <img alt="Spring Boot" src="https://img.shields.io/badge/Spring%20Boot-4.0.6-6DB33F?style=flat-square&logo=springboot">
  <img alt="PostgreSQL" src="https://img.shields.io/badge/PostgreSQL-4169E1?style=flat-square&logo=postgresql&logoColor=white">
  <img alt="Redis" src="https://img.shields.io/badge/Redis-DC382D?style=flat-square&logo=redis&logoColor=white">
  <img alt="Flyway" src="https://img.shields.io/badge/Flyway-Migrations-CC0200?style=flat-square&logo=flyway">
</p>

## Architecture

![Korean Pathway CRM system overview](docs/architecture.svg)

The API uses JWT authentication and role/record-scope checks, persists CRM data in PostgreSQL, and can use Redis for selected cache/rate-limit features. Signed mock webhook events are deduplicated before background processing.

Korean Pathway CRM is a single-organization CRM backend being developed as a learning and portfolio project, one business module at a time.

## Try the backend demo

Use Docker Desktop with Linux containers and run these commands from the repository root in PowerShell.

```powershell
if (!(Test-Path .env)) { Copy-Item .env.example .env }
notepad .env
```

Set `DB_PASSWORD`, `JWT_SIGNER_KEY` (at least 64 UTF-8 bytes), and `MOCK_WEBHOOK_SECRET` in the ignored `.env` file. The example uses the `dev` profile, fictional data, and the local mock webhook and worker. The backend binds to `127.0.0.1:18081` by default.

```powershell
docker compose up --build --wait
./backend/scripts/demo-webhook-lead.ps1
```

The demo logs in as the local System Admin, sends the same signed submission twice, verifies that both responses reference one integration event, waits for the worker to create an unassigned `OPEN` Lead, then reads the Lead through the authenticated API. Each run adds a fictional Lead to the local demo database.

- [OpenAPI UI on the local demo](http://localhost:18081/crm-korean/swagger-ui/index.html)
- [Webhook metrics and a PostgreSQL backup/restore drill](backend/OPS-07.md)
- [Lead Dashboard API and reproducible benchmark](backend/DASHBOARD.md)

## Current implementation

The current backend includes:

- Username/password authentication with BCrypt and JWT access tokens.
- Refresh-token rotation and logout/revocation, with [optional Redis caching for revoked access-token IDs](backend/DEVELOPMENT.md#cache-revoked-access-token-ids).
- Optional Redis-backed login rate limiting with atomic counters, HTTP 429/Retry-After and fail-closed HTTP 503 handling. See [the setup and behavior](backend/LOGIN_RATE_LIMITING.md).
- User administration, personal profile updates, password changes, filtering and pagination.
- Role-based permissions. Each user has one role; a user's permissions come from that role. Permission codes are application-managed reference data.
- PostgreSQL schema migrations managed by Flyway, including reference data and optional local demo fixtures.
- Shared API response and exception handling.
- Lead intake, assignment, stage transitions and consultation activities, plus conversion to a Customer after a contract is recorded.
- Customer management and Student Profile creation, updates, stage changes and closure.
- Lead dashboard for Manager and System Admin, with optional Redis caching and a paginated Lead drill-down. [API and benchmark](backend/DASHBOARD.md)
- Simulated Lead webhooks with signature verification, PostgreSQL deduplication, and a background worker with bounded retries and expiring leases.
- Docker Compose for local development, with PostgreSQL, Redis, app health checks, and dev-only authenticated webhook metrics.

The CRM domain schema also models school applications, documents, tasks and financial records. Live Facebook/Zalo integration, omnichannel messaging, public hosting and a frontend are planned.

## Technology

- Java 17 and Spring Boot 4.0.6
- Spring MVC, Spring Security, JWT and Bean Validation
- Spring Data JPA, PostgreSQL and Flyway
- MapStruct
- Maven Wrapper

The sections below cover running the backend directly on Windows and calling its APIs.

## Requirements

- JDK 17 or later
- PostgreSQL 14 or later
- Git

## Run locally on Windows

1. Clone the repository and enter its root directory:

   ```powershell
   git clone https://github.com/NguyenChien536/Korean-Pathway-CRM.git
   Set-Location Korean-Pathway-CRM
   ```

2. Create a local PostgreSQL database. The default local connection uses database `crm_korean`, username `postgres` and port `5432`. Override these with `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USERNAME` and `DB_PASSWORD` if your setup differs.

3. Initialize a persistent local JWT signing key once:

   ```powershell
   .\backend\scripts\initialize-local-jwt.ps1
   ```

   This creates `backend/.local/jwt.properties`, which is ignored by Git. Keep it between restarts. The key must contain at least 64 UTF-8 bytes for HS512. Do not commit this file or use a development key in a shared environment.

4. Start the backend from the repository root:

   ```powershell
   .\backend\mvnw.cmd -f backend\pom.xml spring-boot:run
   ```

   The API base URL is `http://localhost:8081/crm-korean`. Flyway applies the regular migrations on startup. Hibernate validates the resulting schema.

## Optional local demo profile

To create the disposable local demo administrator and load fictional person/lead records, start with the `dev` profile. Follow [backend/DEVELOPMENT.md](backend/DEVELOPMENT.md) for the exact setup and API examples.

The demo administrator is intended only for a disposable local database. Do not use the `dev` profile or its public sample credentials with shared or production data.

## First administrator on a hosted database

Keep `SPRING_PROFILES_ACTIVE=default` on a hosted service. To create its first System Admin, set these environment variables in the hosting dashboard, then deploy an image that includes this feature:

| Variable | Value |
| --- | --- |
| `BOOTSTRAP_ADMIN_ENABLED` | `true` for the initial startup only |
| `BOOTSTRAP_ADMIN_USERNAME` | Your chosen administrator username, 2-100 characters |
| `BOOTSTRAP_ADMIN_EMAIL` | Your administrator email |
| `BOOTSTRAP_ADMIN_FULL_NAME` | Administrator display name, 2-200 characters |
| `BOOTSTRAP_ADMIN_PASSWORD` | A private password, 8-72 characters and at most 72 UTF-8 bytes, with uppercase, lowercase, number and symbol |

Flyway seeds the system roles before the startup runner executes. The runner locks the `SYSTEM_ADMIN` role and creates a BCrypt-hashed account only if no active System Admin exists. Concurrent starts serialize on this lock. It never overwrites an existing admin's password or promotes an existing account with matching username/email. Invalid configuration or identity collisions fail startup without logging the supplied credentials. No new database migration is required.

After the service is Live, verify login with `POST /crm-korean/api/v1/auth/token`, then set `BOOTSTRAP_ADMIN_ENABLED=false`, delete `BOOTSTRAP_ADMIN_PASSWORD` from the hosting environment and redeploy. The account remains in PostgreSQL. This feature creates the initial administrator; it is not a password-reset mechanism. Without opt-in, the default profile does not create any account. The existing local `dev` runner is skipped when explicit bootstrap is enabled.

On Render, deploy the published GHCR image containing the change, use the same region for Web Service, PostgreSQL and Key Value, and set the health check path to `/crm-korean/actuator/health`. Image-backed services need a manual deploy or deploy-hook/API integration when a new image is published; editing local code does not update an already deployed image.

## API examples

The current API includes:

- `POST /crm-korean/api/v1/auth/token` — log in and receive access/refresh tokens.
- `POST /crm-korean/api/v1/auth/refresh` — rotate a refresh token.
- `POST /crm-korean/api/v1/auth/logout` — revoke the session and invalidate the access token.
- `/crm-korean/api/v1/users` — user administration and the signed-in user's `/me` endpoints.
- `/crm-korean/api/v1/roles` — role management and role-permission assignment.
- `/crm-korean/api/v1/permissions` — read the application-managed permission catalog.
- `POST /crm-korean/api/v1/student-profiles` — open a new study-abroad profile for an active Customer within the caller's scope. The server selects the default profile pipeline, its initial stage, and the Customer's assigned counselor.

Use the OpenAPI UI at `http://localhost:8081/crm-korean/swagger-ui/index.html` while the backend is running.

## Tests and database migrations

Run the regular automated suite from the repository root:

```powershell
.\backend\mvnw.cmd -f backend\pom.xml test
```

Most tests use an in-memory H2 database for speed. The Flyway smoke test and the Lead-conversion and Student-Profile business tests run against a separate PostgreSQL database when `MIGRATION_TEST_DB_URL`, `MIGRATION_TEST_DB_USERNAME` and `MIGRATION_TEST_DB_PASSWORD` are provided; the GitHub Actions workflow supplies them automatically. A separate PostgreSQL security-policy run and local database instructions are documented in [backend/DEVELOPMENT.md](backend/DEVELOPMENT.md).

Versioned migration files are in `backend/src/main/resources/db/migration`:

- `V<n>__description.sql` runs once in version order. Do not edit an already-applied migration; create a new version for a schema change.
- `R__description.sql` is repeatable and runs again when its contents change. Its changes must be safe to repeat.
- Local-only demo fixtures are in `backend/src/main/resources/db/demo` and are loaded by the `dev` profile.

## Project documents

- [Local development and API examples](backend/DEVELOPMENT.md)
- [API data, error and logging conventions](backend/API_DATA_CONVENTIONS.md)
- [Lead access policy](backend/LEAD_ACCESS_POLICY.md)
- [Person contact policy for Lead creation](backend/PERSON_CONTACT_POLICY.md)
