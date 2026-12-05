# Policy Overview BFF

Backend-for-Frontend service that aggregates, transforms and serves insurance policy data for Chubb APAC's **Policy Overview Dashboard**.

## Overview

- **Stack:** Java 25 · Spring Boot 3.5 · PostgreSQL 17 · Liquibase · OpenAPI 3 (contract-first) · Caffeine cache · Kafka (KRaft) · Testcontainers · k6
- **Endpoints:** list/search policies (multi-select filters, free-text search, sort, paging), get a policy, bulk-flag for review, portfolio summary
- **Events:** publishes `PolicyFlaggedForReview`; consumes `PolicyStatusChanged` idempotently, with a dead-letter topic
- **New here?** Start with the [high-level design and onboarding guide](docs/HLD.md): diagrams of every flow, from client to database, cache and Kafka, plus what each endpoint can do.
- **Docs:** [HLD / onboarding](docs/HLD.md) · [Requirements](docs/REQUIREMENTS.md) · [Plan](docs/IMPLEMENTATION_PLAN.md) · [Architecture](docs/ARCHITECTURE.md) · [Events](docs/EVENTS.md) · [Performance](docs/PERFORMANCE.md) · [Demo script](docs/DEMO.md) · [Decisions & assumptions](NOTES.md) · [AI journal](.claude/ai-journal.md) · [Prompts](prompts/)

## Architecture

> This diagram is the summary. **[docs/HLD.md](docs/HLD.md)** walks through each flow step by step: list and search, summary cache hit and miss, flag → cache eviction → Kafka, and status-change consumption with the DLT. It also covers the data model and a code map.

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

**Layer rules: dependencies point inward** (`api → service → domain ← infrastructure`). The `domain` is plain Java: records, enums, port interfaces and exceptions, with no Spring, JPA, Jackson or Kafka types. Services depend only on domain ports. Controllers implement the interfaces generated from [`policies-api.yaml`](src/main/resources/openapi/policies-api.yaml) and only map between DTOs and domain types. JPA entities, Kafka adapters and the cache live in `infrastructure`, which implements the ports. `LayeredArchitectureTest` (ArchUnit) enforces these rules and checks for package cycles, so a violation fails the build. Details, request flow and the messaging layout are in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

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

## API refe

Contract: [`src/main/resources/openapi/policies-api.yaml`](src/main/resources/openapi/policies-api.yaml) (also rendered in Swagger UI). Every error is an RFC 7807 `ProblemDetail` (`application/problem+json`) with `type`, `title`, `status`, `detail`, `instance` and `correlationId`. Validation errors also carry an `errors[]` list. Send `X-Correlation-Id` to trace a request; it's echoed back, or generated when missing.

| Method | Path | Description |
|---|---|---|
| GET | `/api/v1/policies` | Paged list. Filters (repeatable = multi-select): `status`, `lineOfBusiness`, `region`; `effectiveDateFrom` / `effectiveDateTo` (inclusive); `flagged`; `expiringWithinDays` (1–365). Search `q` (2–100 chars, contains, case-insensitive, over policy number, policyholder and underwriter). `page` (0-based), `size` (default 20, max 100), `sort=field,asc\|desc` (one whitelisted field, default `effectiveDate,desc`) |
| GET | `/api/v1/policies/{id}` | One policy; 404 if unknown |
| PATCH | `/api/v1/policies/flag` | Body `{"policyIds":[…1–100 UUIDs], "reason":"optional"}`. Always 200 with `flaggedIds`, `alreadyFlaggedIds`, `notFoundIds`; a duplicate ID → 400 |
| GET | `/api/v1/policies/summary` | Counts by status, premium by line of business **per currency**, expiring soon (`expiringWithinDays`, default 30), `flaggedCount`, `generatedAt`. Cached |

```bash
# Active Singapore policies, highest premium first
curl "http://localhost:8080/api/v1/policies?status=ACTIVE&region=SINGAPORE&sort=premiumAmount,desc&size=5"

# Multi-select + click-through filters, and free-text search
curl "http://localhost:8080/api/v1/policies?status=ACTIVE&status=PENDING&lineOfBusiness=MARINE&flagged=true"
curl "http://localhost:8080/api/v1/policies?q=marine"

# One policy
curl http://localhost:8080/api/v1/policies/1028cd9a-3ab2-40c3-9b66-a9d4f28179f2

# Flag for review (1 new, 1 already flagged, 1 unknown in the seed data)
curl -X PATCH http://localhost:8080/api/v1/policies/flag -H "Content-Type: application/json" \
  -d '{"policyIds":["1ecddcbe-13dc-4fa7-9846-4e18fb4f0e9c","74607ac0-1301-466a-b3c3-97b20299eb4b","00000000-0000-4000-8000-000000000000"],"reason":"Premium unusually high"}'

# Summary, with a 60-day "expiring soon" window
curl "http://localhost:8080/api/v1/policies/summary?expiringWithinDays=60"
```

On PowerShell use `curl.exe`. [docs/DEMO.md](docs/DEMO.md) has the full responses.

## Configuration

Everything comes from environment variables (or `.env` with Docker Compose); the defaults in `application.yml` and `docker-compose.yml` are local-only values. See [`.env.example`](.env.example).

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
| Unit (`*Test`, 144 tests) | Surefire | Services with Mockito (flagging, status transitions, summary); mappers, sort parser, search-criteria and page rules; controller slice (`@WebMvcTest`: validation and ProblemDetail shapes); correlation-ID and request-logging filters; cache invalidator; publish task and listener; JPA specifications. `LayeredArchitectureTest` (ArchUnit) enforces the layer rules |
| Integration (`*IT`, 52 tests) | Failsafe | Real PostgreSQL 17 and Kafka through Testcontainers singleton containers: end-to-end API calls, the OpenAPI contract, Liquibase migrations and rollback, the persistence adapter, summary caching and eviction, flagged events, the status-change consumer (duplicates, DLT, a two-consumer race), and a flag request with the broker down |

Last run: **BUILD SUCCESS**, 196 tests, 0 failures, about 2 min 40 s. Coverage (JaCoCo, unit + integration merged, report at `target/site/jacoco/index.html`): **96.0 % instructions, 86.6 % branches, 94.7 % lines** of hand-written code. The report's own total is lower (≈ 62 %) because it also counts the generated OpenAPI DTOs.

## Performance

Target from the brief: **p95 < 300 ms for list and detail at 50 concurrent sessions**. The k6 script [`perf/policies-load.js`](perf/policies-load.js) ramps to 50 VUs on ~100k rows (`LIQUIBASE_CONTEXTS=seed,perf`), with a 60 % list / 40 % detail mix and per-endpoint thresholds. Results, environment and how to run it: [docs/PERFORMANCE.md](docs/PERFORMANCE.md).

## Caching and events

- **Cache:** only the summary is cached (`policySummary`, Caffeine, keyed by `expiringWithinDays`). After the commit of any write that changes data (a new flag, or an applied status change), the whole cache is evicted. A 60 s TTL is the safety net. List pages and single policies are not cached: their key space is large and they're already fast (D10). The cache is local to each instance; Redis or broadcast eviction would be the multi-instance path.
- **Outbound:** `policy.flagged-for-review.v1`, one event per **newly** flagged policy, keyed by `policyId`, published **after commit** on a bounded executor so Kafka never slows the HTTP response (D11, D26). If the broker is down, the event is logged at ERROR as lost; the transactional outbox is the production fix.
- **Inbound:** `policy.status-changed.v1`. It's made **effectively-once** by a `processed_event` table written in the same transaction as the update. It applies an explicit transition table (`PENDING → ACTIVE|CANCELLED`, `ACTIVE → EXPIRED|CANCELLED`) and dead-letters invalid transitions, unknown policies and malformed JSON to `.DLT` without retrying them. Transient errors get 3 retries with backoff, then go to the DLT.
- Envelope (`eventId`, `eventType`, `schemaVersion`, `occurredAt`, `correlationId`, `payload`), schemas and guarantees: [docs/EVENTS.md](docs/EVENTS.md).

## Demo

[docs/DEMO.md](docs/DEMO.md) is a step-by-step script of about 8 minutes, with exact commands and real output. It covers core endpoints and errors, cache hit/miss and metrics, flag → one event → cache eviction, idempotent status-change consumption and dead-lettering.

[`bruno/`](bruno/) is a [Bruno](https://www.usebruno.com/) collection with 60 requests, each with tests: features and validation errors for every endpoint, health probes, and a cache hit → flag → eviction sequence. Open the folder in Bruno, select the `local` environment, and run the folders in order on a fresh `docker compose down -v` start. Kafka status-change events aren't HTTP calls, so they stay in DEMO.md section 4.

## Trade-offs

The full list, with the alternatives rejected, is in [NOTES.md](NOTES.md) (D1–D26, A1–A13, "Deliberately not built"). The main ones:

- **PostgreSQL instead of SQL Server:** lighter and faster in Testcontainers. The schema avoids Postgres-only features, but the formatted-SQL changesets would need rewriting for Azure SQL (D2).
- **After-commit publish instead of an outbox:** no phantom events on rollback, but an event is lost if the broker is down at that moment (logged with IDs, D11).
- **Local cache instead of Redis:** zero infrastructure for one instance. With several instances, each one can serve a stale summary for up to the TTL.
- **Offset pagination:** matches the dashboard's page numbers; deep pages get slower (D8).
- **`LIKE '%q%'` search:** portable but a table scan; `pg_trgm` is the scale path ([PERFORMANCE.md](docs/PERFORMANCE.md)).
- **Flag body as an object** (`{policyIds, reason}`) rather than the brief's bare array, so it can grow without a breaking change (D23).

## What's next

- Transactional outbox (or Debezium CDC) for guaranteed event delivery
- Redis or broadcast eviction for a cache shared across instances
- AuthN/Z at the gateway, and per-region data access rules
- Keyset pagination and a capped or estimated count for deep pages
- Trigram index for text search at larger volumes
- Schema Registry with compatibility checks for the event contracts
- `processed_event` retention job; an unflag endpoint; FX conversion for cross-currency premium totals

## AI collaboration

This service was built with Claude Code as the primary working interface. Every prompt is in [`prompts/`](prompts/), and the accept/challenge/override log is in [`.claude/ai-journal.md`](.claude/ai-journal.md).
