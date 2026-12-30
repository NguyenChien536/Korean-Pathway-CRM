# Korean Pathway CRM

<p align="center">
  <strong>A production-oriented Spring Boot CRM backend for a Korean study-abroad consulting center.</strong><br>
  JWT &amp; RBAC security · Lead-to-Student lifecycle · Redis caching &amp; rate limiting · Signed webhook worker · Docker &amp; AWS EC2 CI/CD.
</p>

<p align="center">
  <a href="https://github.com/NguyenChien536/Korean-Pathway-CRM/actions/workflows/flyway-migration.yml"><img alt="Backend CI" src="https://github.com/NguyenChien536/Korean-Pathway-CRM/actions/workflows/flyway-migration.yml/badge.svg"></a>
  <img alt="Java 17" src="https://img.shields.io/badge/Java-17-ED8B00?style=flat-square&logo=openjdk&logoColor=white">
  <img alt="Spring Boot 4.0.6" src="https://img.shields.io/badge/Spring%20Boot-4.0.6-6DB33F?style=flat-square&logo=springboot&logoColor=white">
  <img alt="PostgreSQL" src="https://img.shields.io/badge/PostgreSQL-16-4169E1?style=flat-square&logo=postgresql&logoColor=white">
  <img alt="Redis" src="https://img.shields.io/badge/Redis-7.4-DC382D?style=flat-square&logo=redis&logoColor=white">
  <img alt="Docker" src="https://img.shields.io/badge/Docker-Compose%20%26%20GHCR-2496ED?style=flat-square&logo=docker&logoColor=white">
</p>

---

## Product UI Prototype (Figma)

> [!NOTE]
> This repository implements the **backend API, persistence layer, background worker, and CI/CD pipeline**. The screens below are exported directly from the companion [**Korean Pathway CRM — Product UI & Prototype (Figma)**](https://www.figma.com/design/VgNPyTHOLGDMFxoZ1nhSyb/Korean-Pathway-CRM-%E2%80%94-Product-UI---Prototype?node-id=3-3) designed around this backend's domain model and 25-permission RBAC schema.

<p align="center">
  <img src="docs/screenshots/dashboard-manager.png" alt="Korean Pathway CRM — Manager Dashboard and Reporting UI Prototype" width="100%">
  <br>
  <em>Manager Dashboard (L2.1): KPI overview, filter bar, counselor performance breakdown, and report export controls.</em>
</p>

| Lead Consultation Kanban (L1.4) | Study-Abroad Student Profile (L1.8) |
|---|---|
| ![Lead Kanban Prototype](docs/screenshots/lead-kanban.png) | ![Student Profile Prototype](docs/screenshots/student-profile.png) |
| *6-stage pipeline with contract-gated conversion guardrail.* | *Multi-university application tracker, cost overview, and key milestones.* |

<p align="center">
  <img src="docs/screenshots/rbac-permissions.png" alt="Korean Pathway CRM — Roles and 25 Backend Permissions Matrix UI Prototype" width="92%">
  <br>
  <em>Roles &amp; Permissions Matrix (L4.2): System roles mapped directly to the 25 backend-enforced permission codes.</em>
</p>

---

## System Architecture

```mermaid
flowchart LR
    subgraph Clients["Clients & Integrations"]
        UI["Frontend / Swagger UI"]
        WH["External Lead Webhook<br/>(HMAC-Signed)"]
    end

    subgraph Backend["Spring Boot 4.0.6 Backend"]
        SEC["Spring Security + OAuth2 RS<br/>JWT · RBAC · Record Scope"]
        RL["Login Rate Limiter<br/>(Atomic Redis Counters)"]
        API["REST Modules<br/>Auth · Users · Roles · Leads<br/>Customers · Profiles · Dashboard"]
        WK["Background Webhook Worker<br/>(Deduplication · Leases · Retries)"]
    end

    subgraph Data["Data & Runtime"]
        PG[("PostgreSQL 16<br/>Flyway V1–V10")]
        RD[("Redis 7.4<br/>Dashboard Cache · JTI Revocation")]
    end

    subgraph CICD["Delivery Pipeline"]
        GH["GitHub Actions CI<br/>Verify · GHCR Publish"]
        EC2["AWS EC2 via OIDC + SSM<br/>Health Check &amp; Rollback"]
    end

    UI --> SEC --> RL --> API
    WH --> API
    API --> PG
    API --> RD
    PG --> WK
    WK --> API
    GH --> EC2
```

### Asynchronous Signed Webhook Processing

```mermaid
sequenceDiagram
    participant Ext as Lead Source (Signed Webhook)
    participant API as MockLeadWebhookController
    participant DB as PostgreSQL (integration_events)
    participant Wk as Background Worker

    Ext->>API: POST signed lead payload (HMAC signature)
    API->>API: Verify signature & request integrity
    API->>DB: Insert event (deduplicated by external event ID)
    API-->>Ext: 202 / 200 (single event reference on duplicates)
    Wk->>DB: Claim event with expiring lease
    Wk->>DB: Create unassigned OPEN Lead (bounded retries on failure)
```

---

## Key Engineering Capabilities

| Area | What Is Implemented |
|---|---|
| **Authentication & Revocation** | BCrypt passwords, HS512 JWT access tokens, refresh-token rotation, logout revocation, and optional Redis caching of revoked token IDs (`jti`). |
| **Login Rate Limiting** | Optional Redis-backed atomic counter limiting with HTTP `429` + `Retry-After` and fail-closed HTTP `503` protection. See [`LOGIN_RATE_LIMITING.md`](backend/LOGIN_RATE_LIMITING.md). |
| **Authorization (RBAC + Scope)** | Single role per user mapped to 25 application-managed permission codes plus record-level access scoping (Manager/System Admin vs. Counselor). See [`LEAD_ACCESS_POLICY.md`](backend/LEAD_ACCESS_POLICY.md). |
| **Lead & Customer Lifecycle** | Lead intake, assignment, stage/status transitions, consultation activities, optimistic versioning, and contract-gated conversion to Customers. See [`LEAD_CONVERSION.md`](backend/LEAD_CONVERSION.md) & [`CUSTOMER_DETAIL.md`](backend/CUSTOMER_DETAIL.md). |
| **Student Profiles** | Study-abroad profile creation, updates, stage progression, completion, cancellation, and reopen workflows with stale-state rejection. |
| **Lead Dashboard & Benchmarks** | UTC date-range aggregation for Manager/Admin with paginated Lead drill-down, optional Redis caching, and reproducible benchmark tooling. See [`DASHBOARD.md`](backend/DASHBOARD.md). |
| **Webhook Intake & Operations** | HMAC-signed webhook verification, PostgreSQL deduplication, background worker with bounded retries & expiring leases, dev-only authenticated metrics, and backup/restore drill. See [`OPS-07.md`](backend/OPS-07.md). |
| **CI/CD & Cloud Deployment** | GitHub Actions pipeline (`flyway-migration.yml`) verifying against PostgreSQL 16 + Redis 7.4, publishing verified images to GHCR, validating AWS OIDC + SSM, and deploying to EC2 (`deploy/deploy-ec2.sh`) with health checks and rollback. |

*Note: The domain schema also models school applications, documents, tasks, and financial records. Live Facebook/Zalo connectors, omnichannel messaging UI, and a deployed frontend remain planned.*

---

## Quick Start

### Option 1 — Docker Compose (Recommended Demo)

Requires **Docker Desktop** (Linux containers) and PowerShell. The stack runs PostgreSQL, Redis, and the Spring Boot API on `127.0.0.1:18081` with health checks.

```powershell
git clone https://github.com/NguyenChien536/Korean-Pathway-CRM.git
Set-Location Korean-Pathway-CRM

if (!(Test-Path .env)) { Copy-Item .env.example .env }
# Fill in DB_PASSWORD, JWT_SIGNER_KEY (>= 64 UTF-8 bytes), and MOCK_WEBHOOK_SECRET
notepad .env

docker compose up --build --wait
```

Run the reproducible signed-webhook deduplication demo:

```powershell
./backend/scripts/demo-webhook-lead.ps1
```

The script signs in as the local `dev` System Admin, sends the same signed lead submission twice, confirms both requests map to one `integration_events` row, waits for the background worker to create an unassigned `OPEN` Lead, and reads it back via the authenticated API.

- **OpenAPI / Swagger UI:** `http://localhost:18081/crm-korean/swagger-ui/index.html`
- **Health Check:** `http://localhost:18081/crm-korean/actuator/health`

### Option 2 — Local Windows (JDK 17 + PostgreSQL 14+)

```powershell
# 1. Generate a persistent local HS512 JWT signing key (gitignored under backend/.local/)
.\backend\scripts\initialize-local-jwt.ps1

# 2. Start the backend (default DB: localhost:5432/crm_korean, override via DB_* env vars)
.\backend\mvnw.cmd -f backend\pom.xml spring-boot:run
```

Local base URL: `http://localhost:8081/crm-korean` · Swagger UI: `http://localhost:8081/crm-korean/swagger-ui/index.html`.  
For the disposable local `dev` seed profile, see [`backend/DEVELOPMENT.md`](backend/DEVELOPMENT.md).

---

## API Overview

Base path: `/crm-korean/api/v1`

| Module | Path | Key Operations |
|---|---|---|
| **Auth** | `/auth/token`, `/auth/refresh`, `/auth/logout` | Login, refresh rotation, session revocation |
| **Users & Access** | `/users`, `/roles`, `/permissions` | User CRUD, `/me` profile, role-permission mapping |
| **Leads** | `/leads`, `/lead-stages`, `/lead-statuses` | Intake, filter/pagination, assignment, stage transitions, activities, conversion |
| **Customers** | `/customers` | Customer records, assignment, detail views |
| **Student Profiles** | `/student-profiles` | Open, update, stage changes, complete, cancel, reopen |
| **Dashboard** | `/dashboard/leads` | Date-range totals, stage breakdown, drill-down |
| **Webhooks** | Mock signed webhook intake | Signature verification, deduplication, async processing |

---

## Testing & Database Migrations

```powershell
.\backend\mvnw.cmd -f backend\pom.xml test
```

- Fast unit/slice tests run on **H2**.
- Flyway smoke tests and Lead/Student-Profile PostgreSQL integration tests execute when `MIGRATION_TEST_DB_URL`, `MIGRATION_TEST_DB_USERNAME`, and `MIGRATION_TEST_DB_PASSWORD` are supplied (configured automatically in GitHub Actions).
- Versioned migrations (`V1`–`V10`) live in `backend/src/main/resources/db/migration/`. Never modify an applied migration; add a new version for schema changes.

---

## First Admin Bootstrap (Hosted Deployments)

When running with `SPRING_PROFILES_ACTIVE=default` on a hosted environment, you can opt in to creating the first `SYSTEM_ADMIN` account on startup:

| Variable | Description |
|---|---|
| `BOOTSTRAP_ADMIN_ENABLED` | Set `true` for the first startup only |
| `BOOTSTRAP_ADMIN_USERNAME` | Admin username (2–100 chars) |
| `BOOTSTRAP_ADMIN_EMAIL` | Admin email |
| `BOOTSTRAP_ADMIN_FULL_NAME` | Display name (2–200 chars) |
| `BOOTSTRAP_ADMIN_PASSWORD` | Strong password (8–72 chars, upper/lower/digit/symbol) |

The runner locks the `SYSTEM_ADMIN` role row so concurrent starts cannot create duplicate admins and never overwrites an existing account. Once verified, disable `BOOTSTRAP_ADMIN_ENABLED=false`, remove `BOOTSTRAP_ADMIN_PASSWORD`, and redeploy.

---

## Documentation Index

- [`backend/DEVELOPMENT.md`](backend/DEVELOPMENT.md) — Local setup, `dev` profile, Redis JTI cache, and API examples
- [`backend/DASHBOARD.md`](backend/DASHBOARD.md) — Lead Dashboard API contract, caching, and benchmark guide
- [`backend/OPS-07.md`](backend/OPS-07.md) — Webhook observability metrics and PostgreSQL backup/restore drill
- [`backend/LOGIN_RATE_LIMITING.md`](backend/LOGIN_RATE_LIMITING.md) — Atomic Redis rate limiting and fail-closed behavior
- [`backend/LEAD_ACCESS_POLICY.md`](backend/LEAD_ACCESS_POLICY.md) — Role and record-level access scoping rules
- [`backend/LEAD_CONVERSION.md`](backend/LEAD_CONVERSION.md) — Contract-gated Lead-to-Customer conversion rules
- [`backend/CUSTOMER_DETAIL.md`](backend/CUSTOMER_DETAIL.md) — Customer detail endpoints and contract
- [`backend/PERSON_CONTACT_POLICY.md`](backend/PERSON_CONTACT_POLICY.md) — Contact validation and deduplication policy
- [`backend/API_DATA_CONVENTIONS.md`](backend/API_DATA_CONVENTIONS.md) — Response envelopes, errors, and logging conventions

## Author

**Nguyễn Đình Chiến** — IT Student @ Hanoi University · [GitHub](https://github.com/NguyenChien536) · [LinkedIn](https://www.linkedin.com/in/%C4%91%C3%ACnh-chi%E1%BA%BFn-nguy%E1%BB%85n-48548a343/)
