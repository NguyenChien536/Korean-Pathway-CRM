# Login rate limiting with Redis

The backend limits `POST /crm-korean/api/v1/auth/token` before credential validation. This is an IP-based request quota, separate from the existing per-account failed-password lockout. Successful, failed and malformed login attempts consume quota. Refresh, logout, GET/OPTIONS and unrelated routes do not consume this quota.

## Enable locally

Start Docker Desktop. If the local Redis container does not exist, run:

```powershell
docker run --detach --name crm-redis --publish 127.0.0.1:6379:6379 redis:7.4-alpine
docker exec crm-redis redis-cli PING
```

For an existing stopped container, use `docker start crm-redis`. The expected PING result is `PONG`.

From the repository root, set the environment for the backend process:

```powershell
$env:LOGIN_RATE_LIMIT_ENABLED = "true"
$env:LOGIN_RATE_LIMIT_MAX_REQUESTS = "10"
$env:LOGIN_RATE_LIMIT_WINDOW_SECONDS = "60"
$env:REDIS_HOST = "localhost"
$env:REDIS_PORT = "6379"
.\backend\mvnw.cmd -f backend\pom.xml spring-boot:run
```

Use the normal local DB/JWT setup in DEVELOPMENT.md. To use disposable demo data, additionally select the `dev` profile as documented there. For IntelliJ, set the same environment variables in Run/Debug Configuration. Setting them in PowerShell affects child processes started from that shell, not an already-running IntelliJ process.

The feature is disabled by default for local development. When enabled, the default policy is 10 requests in a 60-second window starting at the first request for an IP. Configure `LOGIN_RATE_LIMIT_KEY_PREFIX` to isolate environments sharing Redis; its default is `crm:rate-limit:login:`. `REDIS_TEST_*` variables are for tests and do not configure a normal backend run.

## Request flow and HTTP contract

1. RequestIdFilter attaches a server-generated request ID.
2. LoginRateLimitFilter runs once in SecurityFilterChain, before bearer authentication/controller handling.
3. When enabled, the service executes one Lua script to increment the shared Redis counter, set its expiration if needed, and calculate the decision. Later attempts never renew the window. A key lacking TTL is repaired.
4. A result of 0 passes the request to authentication. The account's existing failed-password lockout still applies.
5. An exceeded quota returns HTTP 429, `Retry-After: <remaining seconds>`, and the standard envelope:

```json
{
  "code": 9010,
  "message": "Bạn đã gửi quá nhiều yêu cầu đăng nhập, vui lòng thử lại sau"
}
```

If Redis cannot return a decision, login fails closed with HTTP 503 and code 9011. Credentials are not checked and no token is issued. Both error responses use `Cache-Control: no-store`, `Pragma: no-cache` and the normal `X-Request-Id`. The configured Redis connection and command timeouts are each one second; total request time can include connection setup overhead. The server does not return exception details or log passwords, token bodies or client IPs from this filter.

## UI behavior and local demo

On the login screen, read `Retry-After` after 429, display the waiting period, and let the user retry after that period. A countdown is a convenience; the backend enforces the policy. For 503, display temporary service unavailability and retain the request ID for troubleshooting. The frontend is not implemented by this change.

For a short Postman demo, set `LOGIN_RATE_LIMIT_MAX_REQUESTS=3`, start the backend, then send four login requests within 60 seconds. With valid credentials, the first three return 200 and the fourth returns 429 with `Retry-After`. Without a valid account, three failed or invalid-body attempts also consume quota. Wait for expiry to try again. Do not delete shared Redis data or use FLUSHDB to reset a demo.

## Scope and limitations

- The local/direct deployment uses `request.getRemoteAddr()` and `server.forward-headers-strategy: none`. Sending arbitrary `Forwarded`, `X-Forwarded-For` or `X-Real-IP` headers cannot choose another counter.
- Users sharing a NAT/proxy IP share quota. Before deploying behind a reverse proxy, explicitly design trusted-proxy handling and tune the policy; simply trusting arbitrary client-supplied headers is unsafe. This is not a complete DDoS or distributed credential-stuffing defense.
- A fixed-window counter can allow a burst across a window boundary. It is not a sliding-window/token-bucket implementation.
- Multiple instances using the same Redis primary, namespace and client key share the counter. Different namespaces have independent quotas. Redis restart/eviction can reset counters; Redis durability/high availability is outside this local setup.
- Atomic script execution prevents other commands from interleaving; it does not give Lua scripts SQL-style rollback for arbitrary script errors.

## Counters and tests

Micrometer registers `crm.auth.login.rate.limit` with the bounded `outcome` values `allowed`, `blocked`, `unavailable`, `bypassed`. `allowed` means the limiter passed the request, not that authentication succeeded. No IP or username metric tags are used. Exporting a monitoring dashboard is a later operational feature; this change does not expose the metrics endpoint publicly.

Run targeted tests from the repository root against disposable/local Redis:

```powershell
$env:REDIS_TEST_HOST = "127.0.0.1"
$env:REDIS_TEST_PORT = "6379"
.\backend\mvnw.cmd -f backend\pom.xml "-Dtest=LoginRateLimitServiceTest,LoginRateLimitFilterTest,LoginRateLimitRedisIntegrationTest,LoginRateLimitHttpIntegrationTest,LoginRateLimitUnavailableHttpIntegrationTest" test
```

Redis integration tests use unique test keys and remove only their own keys. Without `REDIS_TEST_HOST`, the real-Redis classes are skipped. CI supplies PostgreSQL and Redis services and runs the full verify suite. Unit tests and a real HTTP timeout test against an unresponsive local socket also verify fail-closed behavior.

Coverage includes threshold/TTL/reset, independent client keys, two independent service clients sharing quota, concurrent calls, actual HTTP 200/401/400/429 behavior, forged forwarding headers, refresh/logout exclusions, disabled mode, fault-injected Redis failure, and a real network timeout.
