# Architecture

> Living document. Update it at the end of each phase and keep it consistent with `NOTES.md`.

## Context

```mermaid
flowchart LR
    FE[Policy Overview Dashboard<br/>front-end] -->|REST /api/v1| BFF[Policy Management BFF<br/>Spring Boot]
    BFF --> DB[(PostgreSQL<br/>Liquibase changelog)]
    BFF --> C[(Cache<br/>Caffeine)]
    BFF -->|policy.flagged-for-review.v1| K[[Kafka]]
    K -->|policy.status-changed.v1| BFF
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

These rules are enforced by `LayeredArchitectureTest` (ArchUnit), so a violation fails the build.

## Request flow: `GET /api/v1/policies`

1. `CorrelationIdFilter` sets the MDC correlation ID.
2. `PolicyController` (implements generated `PoliciesApi`) validates the input and maps it to `PolicySearchCriteria`.
3. `PolicyQueryService.search(criteria)` calls the `PolicyRepository` port.
4. `PolicyPersistenceAdapter` builds a JPA `Specification`, runs a paged query, and maps entity → domain.
5. The controller maps domain → `PolicyPage` DTO.

## Key decisions

See `NOTES.md` (D1–D12). The rationale for the most-asked ones:

- **Separate JPA entity vs domain model:** costs one mapper, but keeps persistence out of the domain and lets domain tests run without Spring.
- **Generated interfaces:** if the spec and code drift, the build breaks.
- **DB-side aggregation for summary:** constant memory, fast at scale, and it can be cached.

## Performance approach

- Indexes on every filter column, plus a unique policy number.
- Page size capped at 100, `open-in-view=false`; 50 concurrent sessions share a Hikari pool of 10 connections.
- Results: see `docs/PERFORMANCE.md`.

## Caching

| Item | Value |
|---|---|
| What | `GET /api/v1/policies/summary` only: the `PolicySummary` returned by `PolicySummaryService.getSummary` (`@Cacheable`). List pages and single policies are **not** cached (NOTES.md, D10) |
| Cache | `policySummary`, Spring Cache on Caffeine, in-process (`infrastructure/cache/CacheConfig`) |
| Key | `expiringWithinDays` (1–365). The summary is global (A10), so nothing else varies |
| TTL | `app.cache.summary-ttl`, default **60 s** (`SUMMARY_CACHE_TTL`), expire-after-write |
| Size | `app.cache.summary-max-size`, default **365** (`SUMMARY_CACHE_MAX_SIZE`): one entry per possible key |
| Eviction | Whole cache cleared **after commit** of a write that changed data: a flag with at least one newly flagged policy; an applied status change from `policy.status-changed.v1` (not a no-op or duplicate). Both go through the domain port `PolicySummaryCacheInvalidator`; the adapter registers an after-commit hook, so a rollback never evicts |
| Safety net | TTL. It bounds staleness for changes that bypass the app (manual SQL) and the small race where a read that started before the commit re-caches old figures just after the eviction |
| Observability | INFO log `summary cache MISS – computing` (the method body only runs on a miss); `/actuator/caches`; `/actuator/metrics/cache.gets?tag=result:hit` (and `miss`), from Caffeine `recordStats` |
| Staleness signal | `generatedAt` in the response is when the figures were computed, so clients can see their age |

**Why the annotation is on the service, not a decorator:** `@Cacheable` sits next to `@Transactional` on `PolicySummaryService`; both are cross-cutting Spring annotations, and the domain stays annotation-free. A decorator would need an extra interface and a `@Primary` bean only to hold one annotation. The cache advice is ordered just outside the transaction advice, so a hit opens no transaction and takes no pooled connection (asserted in `SummaryCacheIT`).

**Why evict rather than update:** recomputing the summary is four indexed aggregate queries; patching cached figures from each write would duplicate the aggregation rules in a second place and drift.

**Multi-instance limitation:** the cache is local to each JVM. With several instances behind a load balancer, a flag on instance A evicts only A's cache; B keeps serving its old summary until its TTL expires (up to 60 s). Fine for one instance (the scope here). The next step is a shared cache (Redis) or broadcasting evictions (e.g. over Kafka) to every instance.

## Messaging (Kafka)

Topics, schemas, retry policy and delivery guarantees are in `docs/EVENTS.md`; this is how the code is arranged.

```mermaid
flowchart LR
    FS[PolicyFlaggingService] -->|PolicyEventPublisher port| PUB[KafkaPolicyEventPublisher]
    PUB -->|after commit| EX[kafkaPublisher executor<br/>2 threads, queue 500]
    EX -->|PublishBatchTask| T1[[policy.flagged-for-review.v1]]
    T2[[policy.status-changed.v1]] --> L[PolicyStatusChangedListener]
    L --> SCS[PolicyStatusChangeService<br/>@Transactional]
    SCS -->|ProcessedEventRepository port| PE[(processed_event)]
    SCS -->|PolicyRepository port| P[(policy)]
    SCS -->|PolicySummaryCacheInvalidator port| C[(summary cache)]
    L -. failure .-> EH[DefaultErrorHandler<br/>retry or not] -.-> DLT[[policy.status-changed.v1.DLT]]
```

| Concern | Where | Notes |
|---|---|---|
| Ports | `domain/port`: `PolicyEventPublisher`, `ProcessedEventRepository` | Services never see Kafka or JDBC types |
| Publishing | `infrastructure/messaging`: `KafkaPolicyEventPublisher`, `PublishBatchTask`, `MessagingConfig#kafkaPublisher` | Envelopes built on the request thread (correlation ID from the MDC); after commit one task per request goes to the bounded executor (D26) |
| Consuming | `PolicyStatusChangedListener` → `PolicyStatusChangeService` | The service owns the transaction (record event ID first, then apply); the listener catches a racing duplicate outside it (A9) |
| Errors | `MessagingConfig#kafkaErrorHandler` | `ErrorHandlingDeserializer` for malformed JSON; non-retryable: invalid transition, unknown policy, invalid envelope; the rest: 3 retries with backoff, then the DLT with a `dlt-reason` header |
| Switch | `app.messaging.enabled` | `false` = no topics, consumer, Kafka health or publishing (`NoOpPolicyEventPublisher`); the API still works |
| Health | `KafkaHealthIndicator` | Visible as `kafka` in `/actuator/health`, not in readiness (D20) |

The status change goes through the JPA entity, so its `@Version` check applies (D16); the flag path stays a conditional JDBC UPDATE. A status change leaves the review flag alone (A11).

## Trade-offs and future work

- Outbox pattern for guaranteed event delivery.
- Redis for a shared cache across instances.
- Keyset pagination for deep pages.
- AuthN/Z at the gateway, and per-region data access rules.
- FX conversion for cross-currency premium totals.
