# Architecture

## Context

```mermaid
flowchart LR
    FE[Policy Overview Dashboard<br/>front-end] -->|REST /api/v1| BFF[Policy Overview BFF<br/>Spring Boot]
    BFF --> DB[(PostgreSQL<br/>Liquibase changelog)]
    BFF --> C[(Cache<br/>Caffeine)]
    BFF -->|policy.flagged-for-review.v1| K[[Kafka]]
    K -->|policy.status-changed.v1| BFF
    BFF -->|unprocessable events| DLT[[policy.status-changed.v1.DLT]]
```

## Layers (dependencies point inward)

```mermaid
flowchart LR
    API[api<br/>controllers, DTO mappers,<br/>exception handler] --> SVC[service<br/>use cases]
    SVC --> DOM[domain<br/>models, rules, ports]
    INF[infrastructure<br/>JPA, Kafka, cache, config] --> DOM
```

| Layer | Owns | Must not depend on |
|---|---|---|
| `api` | Generated interfaces/DTOs, controllers, mapping, HTTP errors | `infrastructure` |
| `service` | Use-case orchestration, transactions | `api`, `infrastructure` |
| `domain` | `Policy`, enums, search criteria, ports, domain exceptions | Anything except `java.*` |
| `infrastructure` | Port implementations (JPA, Kafka), config | `api` |

`LayeredArchitectureTest` (ArchUnit) enforces these rules, so a violation fails the build.

## API flows

Common to all four: `CorrelationIdFilter` (`X-Correlation-Id` → MDC) and `RequestLoggingFilter` wrap every request. `GlobalExceptionHandler` turns every error into an RFC 7807 `ProblemDetail`. `PolicyController` implements the generated `PoliciesApi`.

### 1. `GET /api/v1/policies`: list, filter, search

```mermaid
flowchart LR
    U([Client]) --> C["PolicyController<br/>validate params + sort whitelist"]
    C --> S["PolicyQueryService.search"]
    S --> A["PolicyPersistenceAdapter<br/>JPA Specification"]
    A --> DB[("PostgreSQL<br/>page query + count")]
    A --> R(["200 PolicyPage"])
    C -.->|invalid input| E(["400 ProblemDetail"])
```

- Only the filters that are present get added (AND across filters, OR within a repeated filter, D18). `q` is a `LIKE` match with `%`/`_` escaped (A5).
- Offset paging: `size` defaults to 20, max 100 (D8). `id` is always added as a tie-breaker sort, so pages never overlap (D9).

### 2. `GET /api/v1/policies/{id}`

```mermaid
flowchart LR
    U([Client]) --> C["PolicyController"]
    C --> S["PolicyQueryService.getById"]
    S --> DB[("PostgreSQL<br/>findById (PK)")]
    S --> R(["200 Policy"])
    S -.->|PolicyNotFoundException| N(["404 ProblemDetail"])
    C -.->|not a UUID| E(["400 ProblemDetail"])
```

### 3. `PATCH /api/v1/policies/flag`: bulk flag

```mermaid
flowchart LR
    U([Client]) --> C["PolicyController<br/>1–100 UUIDs"]
    C --> S["PolicyFlaggingService.flag<br/>@Transactional"]
    S --> DB[("PostgreSQL<br/>UPDATE … WHERE flagged_for_review = FALSE<br/>update count 1/0 per ID")]
    S --> R(["200 flaggedIds · alreadyFlaggedIds · notFoundIds<br/>does not wait for Kafka"])
    S -. after commit .-> CA[("evict policySummary")]
    S -. after commit .-> K[["kafkaPublisher executor →<br/>policy.flagged-for-review.v1"]]
    C -.->|"duplicate IDs or invalid body"| E(["400 ProblemDetail"])
```

- The update count from each conditional UPDATE says exactly which IDs were **newly** flagged. A concurrent writer sees `TRUE` and updates 0 rows (D16).
- Events and the eviction happen only for newly flagged IDs, so a repeated request does neither (A2).
- After commit, off the request thread: no phantom event on rollback, and Kafka never slows the response (D11, D26). Broker down → the event is lost and logged at ERROR with its IDs. The production fix is an outbox.

### 4. `GET /api/v1/policies/summary`: cached aggregates

```mermaid
flowchart LR
    U([Client]) --> C["PolicyController"]
    C --> K{"@Cacheable policySummary<br/>key = expiringWithinDays"}
    K -->|hit| R(["200 PolicySummary"])
    K -->|miss| S["PolicySummaryService<br/>4 aggregate queries"]
    S --> DB[("PostgreSQL")]
    S -->|store| R
```

- A hit opens no transaction and takes no DB connection (asserted in `SummaryCacheIT`).
- Eviction happens after the commit of a flag or an applied status change. The 60 s TTL is the safety net (see [Caching](#caching)).

## Key decisions

All decisions are in `NOTES.md` (D1–D26, A1–A13). The ones examiners ask about most:

- **Separate JPA entity vs domain model:** costs one mapper, but domain tests need no Spring.
- **Generated interfaces:** if the spec and the code drift apart, the build breaks.
- **DB-side aggregation for the summary:** constant memory, and the result is cacheable.
- **Two locking styles (D16):** flagging uses a conditional JDBC UPDATE; a status change goes through the JPA entity with `@Version` and is retried on conflict.
- **Effectively-once consumer (A9):** `processed_event` is inserted first, in the same transaction as the update. A racing duplicate fails on the primary key.

## Final state vs NOTES.md

All of D1–D26 and A1–A13 are implemented. Where the build refines a decision:

| Area | NOTES.md says | As built | Why |
|---|---|---|---|
| Publisher (D26) | `@Async` bounded publisher | An explicit `PublishBatchTask` per request on the bounded `kafkaPublisher` executor, handed over by an after-commit hook | An `@Async` rejection handler can't see which event IDs were lost (D11) |
| DLT name (D21) | `<topic>.DLT` | Set **explicitly** on `DeadLetterPublishingRecoverer` | Spring Kafka 3.x defaults to `<topic>-dlt`, which doesn't exist with auto-create off |
| Kafka health (D20) | Under `/actuator/health` | Custom `KafkaHealthIndicator` (AdminClient), not in readiness | Boot 3.5 has none |
| "Today" | Not stated | One UTC `Clock` (`ClockConfig`) for the list filter and the summary | The tile and its click-through list always agree; tests can fix the time |
| API docs | Swagger UI on the static spec | Swagger UI loads `/openapi/policies-api.yaml`. `/v3/api-docs` stays on only because springdoc needs it | YAML stays the single source of truth (a test asserts it) |
| Error body | `ProblemDetail` + `correlationId` | Plus optional `errors[{field, message}]` on validation errors | Front end can highlight the field |
| Correlation ID | `X-Correlation-Id` + MDC | Unsafe values are replaced by a generated ID; the request log omits the query string | Log injection; `q` can hold a name (PII) |
| Test containers (D12) | One abstract base class | `AbstractIntegrationTest` (singletons) + `AbstractMessagingIT` (the only context whose consumer runs) | Several contexts in one consumer group stole each other's events |

## Performance

- An index on every filter column, plus a unique `policy_number`.
- `size` ≤ 100, `open-in-view=false`: 50 concurrent sessions share a Hikari pool of 10.
- Results: `docs/PERFORMANCE.md`.

## Caching

| Item | Value |
|---|---|
| What | `GET /api/v1/policies/summary` only (`@Cacheable` on `PolicySummaryService.getSummary`). Lists and single policies are **not** cached (D10) |
| Cache | `policySummary`, Spring Cache on Caffeine, in-process (`infrastructure/cache/CacheConfig`) |
| Key | `expiringWithinDays` (1–365). The summary is global (A10) |
| TTL / size | `SUMMARY_CACHE_TTL` 60 s expire-after-write; `SUMMARY_CACHE_MAX_SIZE` 365 (one entry per key) |
| Eviction | Whole cache, **after commit**, when a flag newly flags ≥ 1 policy or a status change is applied. Goes through the `PolicySummaryCacheInvalidator` port, so a rollback never evicts |
| Safety net | The TTL bounds staleness from manual SQL and from a read that re-caches just after an eviction |
| Observability | INFO `summary cache MISS – computing`; `/actuator/caches`; `/actuator/metrics/cache.gets?tag=result:hit` / `miss` |
| Staleness signal | `generatedAt` in the response |

- **Annotation on the service, not a decorator:** sits beside `@Transactional` and keeps the domain annotation-free. Cache advice is ordered outside the transaction, so a hit uses no connection.
- **Evict rather than update:** patching cached figures would duplicate the aggregation rules.
- **Multi-instance limit:** each JVM has its own cache, so other instances can be stale for up to the TTL. Next step: Redis, or broadcasting evictions.

## Messaging (Kafka)

Topics, schemas and guarantees: `docs/EVENTS.md`. Publishing is shown in [flow 3](#3-patch-apiv1policiesflag-bulk-flag). Consuming:

```mermaid
flowchart LR
    T[["policy.status-changed.v1"]] --> L["PolicyStatusChangedListener"]
    L --> S["PolicyStatusChangeService @Transactional<br/>1 INSERT processed_event<br/>2 load policy (@Version)<br/>3 check transition → UPDATE"]
    S --> DB[("PostgreSQL")]
    S -. after commit .-> CA[("evict policySummary")]
    L -.->|"malformed JSON · unknown policy · invalid transition<br/>(no retry)"| DLT[["policy.status-changed.v1.DLT"]]
    L -.->|"transient error: 3 retries, then"| DLT
```

| Concern | Where | Notes |
|---|---|---|
| Ports | `domain/port`: `PolicyEventPublisher`, `ProcessedEventRepository` | Services never see Kafka or JDBC types |
| Publishing | `KafkaPolicyEventPublisher`, `PublishBatchTask`, `MessagingConfig#kafkaPublisher` | Envelope built on the request thread (correlation ID from MDC); one task per request goes to the bounded executor (D26) |
| Consuming | `PolicyStatusChangedListener` → `PolicyStatusChangeService` | Same status → no-op; a redelivered event → duplicate, skipped; a racing duplicate is caught outside the transaction (A9) |
| Errors | `MessagingConfig#kafkaErrorHandler` | `ErrorHandlingDeserializer`; non-retryable errors go straight to the DLT; the rest get 3 retries with backoff, then the DLT, with a `dlt-reason` header |
| Ordering | Key = `policyId` | All events for one policy arrive in order (D17) |
| Switch | `app.messaging.enabled` | `false` = no topics, consumer, Kafka health or publishing; the API still works |
| Health | `KafkaHealthIndicator` | `kafka` in `/actuator/health`, not in readiness (D20) |

A status change never touches the review flag (A11).

## Future work

Outbox for guaranteed delivery · Redis shared cache · keyset pagination · AuthN/Z at the gateway with per-region access · FX conversion for cross-currency totals.
