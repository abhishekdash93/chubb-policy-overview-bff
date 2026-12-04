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
- Page size capped at 100, `open-in-view=false`, and Hikari pool sized for 50 concurrent sessions.
- Results: see `docs/PERFORMANCE.md`.

## Caching

- _What is cached, key, TTL, eviction triggers, multi-instance limitation._

## Messaging (Kafka)

- _Topics, envelope, idempotency, error handling. See `docs/EVENTS.md`._

## Trade-offs and future work

- Outbox pattern for guaranteed event delivery.
- Redis for a shared cache across instances.
- Keyset pagination for deep pages.
- AuthN/Z at the gateway, and per-region data access rules.
- FX conversion for cross-currency premium totals.
