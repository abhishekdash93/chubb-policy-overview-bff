# Policy Overview BFF

Backend-for-Frontend service that aggregates, transforms and serves insurance policy data for Chubb APAC's **Policy Overview Dashboard**.

## Overview

- **Stack:** Java 25 · Spring Boot 3.5 · PostgreSQL 17 · Liquibase · OpenAPI 3 (contract-first) · Caffeine cache · Kafka (KRaft) · Testcontainers · k6
- **Endpoints:** list/search policies (multi-select filters, free-text search, sort, paging), get a policy, bulk-flag for review, portfolio summary
- **Events:** publishes `PolicyFlaggedForReview`; consumes `PolicyStatusChanged` idempotently, with a dead-letter topic
- **Docs:** [HLD / onboarding](docs/HLD.md) · [Requirements](docs/REQUIREMENTS.md) · [Plan](docs/IMPLEMENTATION_PLAN.md) · [Architecture](docs/ARCHITECTURE.md) · [Events](docs/EVENTS.md) · [Performance](docs/PERFORMANCE.md) · [Demo script](docs/DEMO.md) · [Decisions & assumptions](NOTES.md) · [AI journal](.claude/ai-journal.md) · [Prompts](prompts/)

## Architecture

```mermaid
flowchart LR
    FE[Dashboard front-end] -->|REST /api/v1| API

    subgraph BFF[Policy Overview BFF]
        API[api<br/>PolicyController implements generated PoliciesApi<br/>PolicyApiMapper · GlobalExceptionHandler]
        SVC[service<br/>PolicyQueryService · PolicyFlaggingService<br/>PolicySummaryService · PolicyStatusChangeService]
        DOM[domain<br/>Policy, enums, criteria<br/>ports · domain exceptions]
        INF[infrastructure<br/>persistence · messaging · cache · config]
        API --> SVC --> DOM
        INF -.implements ports.-> DOM
    end

    INF --> DB[(PostgreSQL<br/>Liquibase)]
    INF --> C[(Caffeine<br/>policySummary)]
    INF -->|policy.flagged-for-review.v1| K[[Kafka]]
    K -->|policy.status-changed.v1| INF
    INF -->|failures| DLT[[policy.status-changed.v1.DLT]]
```

**Dependencies point inward** (`api → service → domain ← infrastructure`). The domain is plain Java (no Spring, JPA, Jackson or Kafka). Controllers implement interfaces generated from [`policies-api.yaml`](src/main/resources/openapi/policies-api.yaml). `LayeredArchitectureTest` (ArchUnit) fails the build on a violation or a package cycle.
A data-flow diagram for each of the 4 endpoints is in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md#api-flows).

## Quick start

Prerequisite: Docker (Desktop or Engine with Compose v2). Nothing else is needed: the image builds the jar with the pinned Maven wrapper.

```bash
docker compose up --build                     # db + kafka + app
docker compose --profile tools up --build     # same, plus Kafka UI
```

The app is ready when `docker compose ps` shows it as `(healthy)` (about 20 s after the image is built). No `.env` is needed: every setting has a default. Copy `.env.example` to `.env` only to change ports or settings.

| URL | What |
|---|---|
| http://localhost:8080/swagger-ui.html | API docs, served from the static contract `openapi/policies-api.yaml` |
| http://localhost:8080/api/v1/policies | The API |
| http://localhost:8080/actuator/health | Health (`/liveness`, `/readiness` groups) |
| http://localhost:8080/actuator/caches | Cache contents (summary cache) |
| http://localhost:8080/actuator/metrics/cache.gets | Cache hit/miss counters |
| http://localhost:8081 | Kafka UI (`--profile tools` only) |

If port 5432 or 8080 is already in use, set `POSTGRES_PORT` or `SERVER_PORT` in `.env`.

Run on the host instead (IDE, hot reload), with only the infrastructure in Docker:

```bash
docker compose up -d db kafka
./mvnw spring-boot:run -Dspring-boot.run.profiles=local      # Windows: mvnw.cmd; `local` = plain-text logs
```

## API reference

Contract: [`policies-api.yaml`](src/main/resources/openapi/policies-api.yaml) (also in Swagger UI). Errors: RFC 7807 `ProblemDetail` with `type`, `title`, `status`, `detail`, `instance`, `correlationId`, plus `errors[]` on validation errors. `X-Correlation-Id` is echoed back, or generated when missing.

| Method | Path | Description |
|---|---|---|
| GET | `/api/v1/policies` | Paged list. Filters (repeatable = multi-select): `status`, `lineOfBusiness`, `region`; `effectiveDateFrom` / `effectiveDateTo` (inclusive); `flagged`; `expiringWithinDays` (1–365). Search `q` (2–100 chars, contains, case-insensitive, over policy number, policyholder and underwriter). `page` (0-based), `size` (default 20, max 100), `sort=field,asc\|desc` (one whitelisted field, default `effectiveDate,desc`) |
| GET | `/api/v1/policies/{id}` | One policy; 404 if unknown |
| PATCH | `/api/v1/policies/flag` | Body `{"policyIds":[…1–100 UUIDs], "reason":"optional"}`. Always 200 with `flaggedIds`, `alreadyFlaggedIds`, `notFoundIds`; a duplicate ID → 400 |
| GET | `/api/v1/policies/summary` | Counts by status, premium by line of business **per currency**, expiring soon (`expiringWithinDays`, default 30), `flaggedCount`, `generatedAt`. Cached |

```bash
# Active Singapore policies, highest premium first
curl "http://localhost:8080/api/v1/policies?status=ACTIVE&region=SINGAPORE&sort=premiumAmount,desc&size=5"

# One policy
curl http://localhost:8080/api/v1/policies/1028cd9a-3ab2-40c3-9b66-a9d4f28179f2

# Flag for review (1 new, 1 already flagged, 1 unknown in the seed data)
curl -X PATCH http://localhost:8080/api/v1/policies/flag -H "Content-Type: application/json" \
  -d '{"policyIds":["1ecddcbe-13dc-4fa7-9846-4e18fb4f0e9c","74607ac0-1301-466a-b3c3-97b20299eb4b","00000000-0000-4000-8000-000000000000"],"reason":"Premium unusually high"}'

# Summary, with a 60-day "expiring soon" window
curl "http://localhost:8080/api/v1/policies/summary?expiringWithinDays=60"
```

On PowerShell, use `curl.exe`. Full responses are in [docs/DEMO.md](docs/DEMO.md).

## Configuration

All settings are environment variables. The defaults are local-only values. See [`.env.example`](.env.example).

| Variable | Default | Purpose |
|---|---|---|
| `SERVER_PORT` | `8080` | App port (host port under Compose) |
| `DB_URL` | `jdbc:postgresql://localhost:5432/policydb` | JDBC URL when the app runs on the host (Compose uses `db:5432`) |
| `DB_USERNAME` / `DB_PASSWORD` | `policy` / `policy` | Datasource credentials (local only) |
| `POSTGRES_USER` / `POSTGRES_PASSWORD` / `POSTGRES_PORT` | `policy` / `policy` / `5432` | Database container credentials and host port |
| `DB_POOL_MAX_SIZE` | `10` | Hikari pool size |
| `LIQUIBASE_CONTEXTS` | `seed` | `seed` = 240 demo rows; `seed,perf` adds ~100k rows (fresh volume); `none` = schema only |
| `SUMMARY_CACHE_TTL` | `60s` | Summary cache time-to-live (safety net behind eviction) |
| `SUMMARY_CACHE_MAX_SIZE` | `365` | Summary cache entries (one per `expiringWithinDays` value) |
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9094` | Broker for the app on the host (Compose uses `kafka:9092`) |
| `KAFKA_PORT` | `9094` | Host port of the broker's external listener |
| `KAFKA_CONSUMER_GROUP` | `policy-overview-bff` | Consumer group of the status-change listener |
| `MESSAGING_ENABLED` | `true` | `false` runs the API without Kafka (no topics, publisher, consumer or Kafka health) |
| `KAFKA_UI_PORT` | `8081` | Kafka UI host port |

## Testing

```bash
./mvnw clean verify          # Windows: mvnw.cmd clean verify. Needs Docker running (Testcontainers)
```

| Level | Runner | What it covers |
|---|---|---|
| Unit (`*Test`, 144 tests) | Surefire | Services (Mockito), mappers, sort/criteria rules, `@WebMvcTest` validation and ProblemDetail shapes, filters, cache invalidator, publisher and listener, JPA specifications, ArchUnit layer rules |
| Integration (`*IT`, 52 tests) | Failsafe | Real PostgreSQL 17 and Kafka (Testcontainers singletons): end-to-end API, OpenAPI contract, Liquibase migrations and rollback, cache hit and eviction, flagged events, consumer duplicates, DLT and a two-consumer race, flagging with the broker down |

Last run: **BUILD SUCCESS**, 196 tests, 0 failures, about 2 min 40 s. JaCoCo (unit + IT merged) on hand-written code: **96.0 % instructions, 86.6 % branches, 94.7 % lines**. The report's own total is about 62 % because it includes the generated DTOs.

## Performance

Target: **p95 < 300 ms for list and detail at 50 concurrent sessions**. [`perf/policies-load.js`](perf/policies-load.js) (k6) ramps to 50 VUs on ~100k rows (`LIQUIBASE_CONTEXTS=seed,perf`), 60 % list / 40 % detail. Results: [docs/PERFORMANCE.md](docs/PERFORMANCE.md).

## Caching and events

- **Cache:** summary only (`policySummary`, keyed by `expiringWithinDays`). Evicted after the commit of any data-changing write, with a 60 s TTL (D10).
- **Outbound:** `policy.flagged-for-review.v1`, one event per **newly** flagged policy, published after commit on a bounded executor (D11, D26).
- **Inbound:** `policy.status-changed.v1`, effectively-once through `processed_event`. Invalid transitions, unknown policies and malformed JSON go straight to `.DLT`; transient errors get 3 retries first.
- Details: [ARCHITECTURE.md](docs/ARCHITECTURE.md#caching) · envelope and schemas: [EVENTS.md](docs/EVENTS.md).

## Demo

- [docs/DEMO.md](docs/DEMO.md): an ~8-minute script with exact commands and real output (endpoints, cache hit/miss, flag → event → eviction, consumer idempotency, DLT).
- [`bruno/`](bruno/): 60 [Bruno](https://www.usebruno.com/) requests with tests. Use the `local` environment and run the folders in order on a fresh `docker compose down -v`. Kafka events are in DEMO.md §4.

## Trade-offs

The full list is in [NOTES.md](NOTES.md) (D1–D26, A1–A13).

- **PostgreSQL, not SQL Server:** faster in Testcontainers. The schema is portable, but the SQL changesets would need rewriting for Azure SQL (D2).
- **After-commit publish, not an outbox:** no phantom events; an event is lost (and logged) if the broker is down (D11).
- **Local cache, not Redis:** no extra infrastructure; with several instances, each can be stale for up to the TTL.
- **Offset pagination:** matches the page numbers in the UI; deep pages are slower (D8).
- **`LIKE '%q%'` search:** portable, but a table scan; `pg_trgm` is the path at scale.
- **Flag body is an object** (`{policyIds, reason}`), not a bare array, so it can grow without breaking clients (D23).

## What's next

- Transactional outbox (or Debezium CDC) for guaranteed event delivery
- Redis or broadcast eviction for a cache shared across instances
- AuthN/Z at the gateway, and per-region data access rules
- Keyset pagination and a capped or estimated count for deep pages
- Trigram index for text search at larger volumes
- Schema Registry with compatibility checks for the event contracts
- `processed_event` retention job; an unflag endpoint; FX conversion for cross-currency premium totals

## AI collaboration

Built with Claude Code. Prompts: [`prompts/`](prompts/). Accept/challenge/override log: [`.claude/ai-journal.md`](.claude/ai-journal.md).
