# Lead dashboard

Manager and System Admin use the date selector on the Lead dashboard to load totals and counts by stage. The endpoint requires the `REPORTS.READ` permission and accepts an access token.

```http
GET /crm-korean/api/v1/dashboard/leads?from=2036-01-01&to=2036-01-25
Authorization: Bearer <accessToken>
```

- Both dates use `yyyy-MM-dd` and include the full UTC day. Select up to 366 dates.
- The date range filters **when each Lead was created**. Counts use its **current** status and stage. Leads and people that were soft deleted are excluded.
- `result` contains `from`, `to`, `totalLeads`, `openLeads`, and `stages`. Each stage row carries its pipeline ID/name, stage ID/code/name and total/open counts. Stages with no matching Leads are omitted. An empty range returns zero counts and an empty array.
- PostgreSQL groups the Leads in one statement. The service sums the groups for both headline counts. JWT and account checks run as part of the normal request.

## Uncached local benchmark

Use a fresh, disposable PostgreSQL database named `crm_dashboard_benchmark` with the backend started against it. For the disposable `dev` profile and demo account, see [DEVELOPMENT.md](DEVELOPMENT.md). Start the backend first so Flyway can create the schema and reference data.

From the repository root, run the following commands. Adjust the PostgreSQL host, port and username to match the disposable database. The Python script prompts for the demo password. It also accepts `CRM_BENCHMARK_USERNAME` and `CRM_BENCHMARK_PASSWORD` from the environment.

```powershell
psql -X -v ON_ERROR_STOP=1 -h 127.0.0.1 -p 5432 -U postgres -d crm_dashboard_benchmark -f backend/benchmarks/seed-lead-dashboard.sql
python backend/benchmarks/lead_dashboard.py --requests 300 --warmup 50 --concurrency 1
```

The seed creates 100,000 synthetic Leads across five stages and 25 days. Every benchmark request checks the fixture totals of 100,000 Leads and 60,000 open Leads. The client reuses one connection per worker and times the request through receipt of its full response. It aborts if a request fails. Authentication to obtain the access token and warm-up requests are outside the measured sample.

Baseline recorded locally on 2026-12-14 with Windows, AMD Ryzen 7 7445HS, 15.3 GiB available to the OS, Java 17.0.19 with a 512 MiB maximum heap, and PostgreSQL 18.4 on the same host. Login rate limiting and the JTI cache were disabled during the run. The endpoint made one aggregate query per request alongside the standard authentication queries.

| Concurrent workers | Warm-up per worker | Measured requests | p50 | p95 | HTTP failures |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 1 | 50 | 300 | 219.62 ms | 280.26 ms | 0 |
| 4 | 50 | 300 | 321.06 ms | 366.76 ms | 0 |

A separate single execution of `EXPLAIN (ANALYZE, BUFFERS)` on the same date range reported 147.696 ms of PostgreSQL execution time. The plan used parallel sequential scans for Leads and Person, a hash join, and partial aggregation. This filter selects practically the entire fixture. The API timings above include HTTP, authentication, and response handling.
