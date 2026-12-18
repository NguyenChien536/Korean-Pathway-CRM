# Lead dashboard

Manager and System Admin use the date selector on the Lead dashboard to load totals and counts by stage. The endpoint requires the `REPORTS.READ` permission and accepts an access token.

```http
GET /crm-korean/api/v1/dashboard/leads?from=2036-01-01&to=2036-01-25
Authorization: Bearer <accessToken>
```

- Both dates use `yyyy-MM-dd` and include the full UTC day. Select up to 366 dates.
- The date range filters **when each Lead was created**. Counts use its **current** status and stage. Leads and people that were soft deleted are excluded.
- `result` contains `from`, `to`, `totalLeads`, `openLeads`, `convertedLeads`, and `stages`. Each stage row includes its pipeline and stage details, along with total, open, and converted counts. `convertedLeads` counts Leads created in the selected range whose current status is `CONVERTED`, regardless of when they converted. Stages with no matching Leads are omitted. An empty range returns zero counts and an empty array.
- PostgreSQL groups the Leads in one statement. The service sums the groups for both headline counts. JWT and account checks run as part of the normal request.

## Paginated Lead list from the dashboard

When a Manager or System Admin clicks a summary card or a stage in the chart, open the existing Lead list with the same date range. Start at `page=0` each time the user changes the filter. Preserve the selected filters when moving to a different page.

```http
GET /crm-korean/api/v1/leads?createdFrom=2036-01-01&createdTo=2036-01-25&page=0&size=20
Authorization: Bearer <accessToken>
```

- For the open count, append `status=OPEN`. For the converted count, append `status=CONVERTED`. For a stage, append its `pipelineId` and `stageId` from the dashboard response.
- `createdFrom` and `createdTo` are optional as a pair and share the dashboard's UTC date boundaries. The Lead list still applies `LEADS.READ` and record scope before pagination. It returns the usual `PageResponse`, including `content`, `totalElements` and `totalPages`.
- The aggregate endpoint returns all matching stage groups. The Lead list reads current data from PostgreSQL. Its total may briefly differ from the chart if Redis could not receive an invalidation.

## Redis cache

Set `LEAD_DASHBOARD_CACHE_ENABLED=true` in the backend process to use Redis for the aggregate. It uses the same `REDIS_HOST` and `REDIS_PORT` as the login limiter. The default TTL is 30 seconds, configurable with `LEAD_DASHBOARD_CACHE_TTL_SECONDS` from 1 to 300 seconds. If environments share Redis, assign a distinct `LEAD_DASHBOARD_CACHE_KEY_PREFIX` to each environment.

Authorization runs before the cache lookup. Both permitted roles see the same aggregate in this single-organization CRM. Cache keys contain both dates and a version identifier. A miss reads PostgreSQL and caches the aggregate. Create, stage change, lost and conversion publish a change event. The listener advances the version after commit, which prevents an earlier request from repopulating the current key with an older result. Old keys expire through TTL.

Redis connection or serialization failures fall back to PostgreSQL. Invalidation failures may leave the cached value visible until its TTL expires. The cache contains aggregate values and is independent of the JTI cache. For a comparable warm-cache benchmark, keep the same database and workload, enable this cache, restart the backend, and run the same script.

### Dashboard cache metrics

In the `dev` profile, a System Admin can read the `crm.dashboard.cache.lookup` counter using an access token.

```http
GET /crm-korean/actuator/metrics/crm.dashboard.cache.lookup?tag=outcome:hit
Authorization: Bearer <accessToken>
```

| Outcome | What it counts |
| --- | --- |
| `hit` | The Dashboard served a valid aggregate from Redis. |
| `miss` | The aggregate key was absent and the Dashboard queried PostgreSQL. |
| `fallback` | The Dashboard used PostgreSQL after a Redis read failure, an unusable value, or an unavailable cache generation. |

The counter records one lookup outcome each time the enabled cache handles a Dashboard request. Outcomes appear after their first occurrence. Compare counter differences over the same interval to calculate the hit share as `hit / (hit + miss + fallback)`. Counters are per application instance and reset on restart.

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

## Warm Redis comparison

The follow-up run used the same host, dataset, date range, JVM limits and HTTP script. Redis 7.4 ran locally and the aggregate TTL was 30 seconds. Each worker made 50 warm-up requests. Both runs returned the expected fixture counts and had zero failures across 300 measured requests each.

| Concurrent workers | p95 without cache | p50 with cache | p95 with cache | p95 reduction |
| ---: | ---: | ---: | ---: | ---: |
| 1 | 280.26 ms | 11.93 ms | 15.80 ms | 264.46 ms (94.4%) |
| 4 | 366.76 ms | 11.92 ms | 20.15 ms | 346.61 ms (94.5%) |

This comparison represents repeated reads of one filter after warming the cache. A cold key or a refresh after a Lead change still runs the aggregate against PostgreSQL. The figures do not extrapolate to arbitrary filter mixes or production traffic.
