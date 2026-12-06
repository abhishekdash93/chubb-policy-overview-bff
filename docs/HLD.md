# Policy Overview BFF: high-level design

> Per-endpoint data-flow diagrams: [ARCHITECTURE.md → API flows](ARCHITECTURE.md#api-flows). Event contracts: [EVENTS.md](EVENTS.md). Decisions `Dn` and assumptions `An`: [NOTES.md](../NOTES.md). API contract: [`policies-api.yaml`](../src/main/resources/openapi/policies-api.yaml).

## Contents

1. [What the service does](#1-what-the-service-does)
2. [Big picture](#2-big-picture)
3. [Layers and components](#3-layers-and-components)
4. [Endpoints and features](#4-endpoints-and-features)
5. [Flow notes: edge cases and decisions](#5-flow-notes-edge-cases-and-decisions)
6. [Policy status rules](#6-policy-status-rules)
7. [Data model](#7-data-model)
8. [Cross-cutting concerns](#8-cross-cutting-concerns)
9. [Where to find things in the code](#9-where-to-find-things-in-the-code)

---

## 1. What the service does

The BFF behind Chubb APAC's **Policy Overview Dashboard** (web and mobile):

- **Reads:** a filterable, searchable, sortable, paged policy list; a single policy; a cached portfolio summary.
- **One write:** bulk-flag policies for review.
- **Publishes** `PolicyFlaggedForReview` to Kafka for each newly flagged policy.
- **Consumes** `PolicyStatusChanged` from the policy administration system, which owns status.

It owns its PostgreSQL database and is contract-first (Java interfaces are generated from the OpenAPI YAML).

## 2. Big picture

```mermaid
flowchart LR
    subgraph CLIENTS["Clients"]
        direction TB
        MOB["📱 Mobile app<br/>(underwriters on the go)"]
        WEB["🖥️ Web dashboard<br/>(Policy Overview)"]
        SWG["🧪 Swagger UI · Bruno<br/>(developers, demo)"]
    end

    GW["API gateway / load balancer<br/>TLS, authentication (A7)<br/><i>not part of this repo</i>"]

    subgraph BFF["Policy Overview BFF · Spring Boot 3.5 · Java 25 · port 8080"]
        direction TB
        F["Servlet filters<br/>CorrelationIdFilter → RequestLoggingFilter"]
        API["API layer<br/>PolicyController (implements generated PoliciesApi)<br/>validation · DTO mapping · ProblemDetail errors"]
        SVC["Service layer (use cases)<br/>PolicyQueryService · PolicySummaryService<br/>PolicyFlaggingService · PolicyStatusChangeService"]
        DOM["Domain<br/>Policy, enums, rules, ports<br/>(plain Java)"]
        subgraph INFRA["Infrastructure adapters"]
            direction LR
            PERS["Persistence<br/>JPA + JDBC"]
            CACHEA["Cache<br/>Caffeine"]
            PUB["Kafka publisher<br/>after commit, async"]
            LIS["Kafka listener<br/>status changes"]
        end
        ACT["Actuator<br/>/actuator/health · caches · metrics"]
        F --> API --> SVC --> DOM
        INFRA -. implements ports .-> DOM
    end

    subgraph DATA["Data stores"]
        direction TB
        PG[("PostgreSQL 17<br/>tables: policy, processed_event<br/>schema by Liquibase")]
        CA[("In-memory cache<br/>policySummary<br/>TTL 60 s")]
    end

    subgraph KAFKA["Kafka (KRaft, 3 partitions per topic, key = policyId)"]
        direction TB
        T1[["policy.flagged-for-review.v1"]]
        T2[["policy.status-changed.v1"]]
        T3[["policy.status-changed.v1.DLT"]]
    end

    UP["Policy administration system<br/>(owns policy status)<br/><i>upstream, simulated in the demo</i>"]
    DOWN["Review workflow · notifications · audit<br/><i>downstream consumers, outside this repo</i>"]
    OPS["Ops: probes and monitoring"]

    MOB & WEB -->|"HTTPS · REST /api/v1 · JSON"| GW --> F
    SWG -->|"HTTP (local)"| F
    PERS -->|"SQL"| PG
    CACHEA --- CA
    PUB -->|"PolicyFlaggedForReview"| T1 --> DOWN
    UP -->|"PolicyStatusChanged"| T2 --> LIS
    LIS -.->|"invalid or failed events"| T3
    OPS --> ACT

    classDef client fill:#e8f1ff,stroke:#3b6fd8,color:#0b2a66
    classDef gw fill:#f4f4f4,stroke:#999,stroke-dasharray:4 3,color:#444
    classDef app fill:#eef9f0,stroke:#2e8b57,color:#0d3b20
    classDef store fill:#fff6e5,stroke:#d08a00,color:#4d3200
    classDef topic fill:#f6ecff,stroke:#8a4fd1,color:#33115c
    classDef ext fill:#fdecec,stroke:#c94b4b,color:#5c1111
    class MOB,WEB,SWG client
    class GW gw
    class F,API,SVC,DOM,PERS,CACHEA,PUB,LIS,ACT app
    class PG,CA store
    class T1,T2,T3 topic
    class UP,DOWN,OPS ext
```

- Clients reach the API through a gateway that handles TLS and authentication. The gateway is outside this repo (A7).
- Services use only domain **ports**. Only the infrastructure adapters know about PostgreSQL, Caffeine and Kafka.
- PostgreSQL is the source of truth. The cache holds only the summary. Events that can't be processed go to the DLT.

## 3. Layers and components

`api → service → domain ← infrastructure`, enforced by `LayeredArchitectureTest` (ArchUnit).

```mermaid
flowchart TB
    subgraph API["api · HTTP in, HTTP out"]
        direction LR
        GEN["PoliciesApi + DTOs<br/><i>generated from policies-api.yaml</i>"]
        CTRL["PolicyController"]
        MAP["PolicyApiMapper<br/>PolicySortParser"]
        EH["GlobalExceptionHandler<br/>→ RFC 7807 ProblemDetail"]
        CTRL -- implements --> GEN
        CTRL --> MAP
    end

    subgraph SERVICE["service · use cases and transactions"]
        direction LR
        QS["PolicyQueryService<br/>list, get by ID"]
        SS["PolicySummaryService<br/>@Cacheable summary"]
        FS["PolicyFlaggingService<br/>bulk flag"]
        CS["PolicyStatusChangeService<br/>apply status events"]
    end

    subgraph DOMAIN["domain · plain Java, no frameworks"]
        direction LR
        MOD["model<br/>Policy · PolicyStatus · LineOfBusiness<br/>Region · Currency · PolicySearchCriteria<br/>PageQuery · PageResult · PolicySummary"]
        PORT["port (interfaces)<br/>PolicyRepository · ProcessedEventRepository<br/>PolicyEventPublisher · PolicySummaryCacheInvalidator"]
        EXC["exception<br/>PolicyNotFound · InvalidStatusTransition<br/>DuplicatePolicyIds · DuplicateEvent"]
    end

    subgraph INFRA["infrastructure · adapters to the outside world"]
        direction LR
        PA["persistence<br/>PolicyPersistenceAdapter · PolicySpecifications<br/>PolicyEntity · ProcessedEventAdapter"]
        CC["cache<br/>CacheConfig · CaffeineSummaryCacheInvalidator"]
        MSG["messaging<br/>KafkaPolicyEventPublisher · PublishBatchTask<br/>PolicyStatusChangedListener · MessagingConfig"]
        CFG["config<br/>CorrelationIdFilter · RequestLoggingFilter<br/>ClockConfig · OpenApiSpecWebConfig"]
    end

    API --> SERVICE --> DOMAIN
    INFRA --> DOMAIN
    MSG -- "calls" --> CS

    classDef a fill:#e8f1ff,stroke:#3b6fd8,color:#0b2a66
    classDef s fill:#eef9f0,stroke:#2e8b57,color:#0d3b20
    classDef d fill:#fffbe6,stroke:#b59b00,color:#3d3400
    classDef i fill:#f6ecff,stroke:#8a4fd1,color:#33115c
    class GEN,CTRL,MAP,EH a
    class QS,SS,FS,CS s
    class MOD,PORT,EXC d
    class PA,CC,MSG,CFG i
```

| Layer | Job | Rule |
|---|---|---|
| `api` | HTTP ⇄ domain, validation, error formatting | No business logic, no infrastructure |
| `service` | One class per use case; owns `@Transactional` and `@Cacheable` | Talks only to domain ports |
| `domain` | Business objects and rules (e.g. allowed status transitions) | No Spring, JPA, Jackson or Kafka |
| `infrastructure` | Database, cache, Kafka, web filters. The Kafka listener is the inbound adapter for events | The only place JPA entities and Kafka types exist |

## 4. Endpoints and features

Base URL `http://localhost:8080`. Swagger UI is at `/swagger-ui.html`.

| Endpoint | Purpose | Features |
|---|---|---|
| `GET /api/v1/policies` | Policy grid | Filtering, multi-select, date range, search, sorting, pagination, click-through filters |
| `GET /api/v1/policies/{id}` | Detail panel | PK lookup, 404 when unknown, UUID validation |
| `PATCH /api/v1/policies/flag` | Bulk "flag for review" | 1–100 IDs, partial success, idempotent, optional `reason`, cache eviction, Kafka event |
| `GET /api/v1/policies/summary` | Headline tiles | SQL aggregation, cached, configurable "expiring soon" window, `generatedAt` |

| Feature | Rule | Example |
|---|---|---|
| Filtering | `status`, `lineOfBusiness`, `region` are enums; an unknown value is a 400 (D15). Different filters are ANDed | `?status=ACTIVE&region=SINGAPORE` |
| Multi-select | Repeat a parameter to OR its values (D18) | `?status=ACTIVE&status=PENDING` |
| Date range | `effectiveDateFrom`/`To`, inclusive; `from > to` is a 400 (A8) | `?effectiveDateFrom=2026-01-01` |
| Search | `q`, 2–100 chars, case-insensitive contains over policy number, policyholder and underwriter; `%`/`_` escaped (A5) | `?q=marine` |
| Sorting | One whitelisted field: `policyNumber`, `policyholderName`, `premiumAmount`, `effectiveDate`, `expiryDate`, `status`. Default `effectiveDate,desc`; `id` tie-breaker (D9) | `?sort=premiumAmount,desc` |
| Pagination | Offset; `size` defaults to 20, max 100; returns `totalElements`, `totalPages` (D8) | `?page=2&size=50` |
| Click-through | `flagged=true`, `expiringWithinDays=N` return the rows behind the summary tiles (D22) | `?expiringWithinDays=30` |
| Flagging | Always 200 with `flaggedIds`, `alreadyFlaggedIds`, `notFoundIds`; a duplicate ID in one request is a 400 (A2) | |
| Correlation ID | `X-Correlation-Id` (letters, digits, `.`, `_`, `-`; ≤ 64 chars) or a generated one; it appears in the header, logs, errors and events | `-H "X-Correlation-Id: demo-1"` |

**Status codes:** `200` · `400` invalid input · `404` unknown policy (single GET only, A3) · `405` · `415` · `500`. All errors are RFC 7807 `ProblemDetail` with `correlationId`, plus `errors[{field, message}]` on validation errors.

## 5. Flow notes: edge cases and decisions

Diagrams: [ARCHITECTURE.md → API flows](ARCHITECTURE.md#api-flows) and [Messaging](ARCHITECTURE.md#messaging-kafka).

**List and get by ID**
- An index on every filter and sort column. `open-in-view=false` means a connection is held only during the service call (pool of 10 for 50 users).
- Known limit: `LIKE '%q%'` scans the table; a trigram index is the path at scale ([PERFORMANCE.md](PERFORMANCE.md)).
- Unknown ID → `PolicyNotFoundException` → 404.

**Summary (cache)**
- Four aggregate queries (counts by status, premium by line of business **per currency**, expiring soon, flagged count).
- Cached per `expiringWithinDays`. The whole cache is evicted **after commit** of a new flag or an applied status change; TTL 60 s. A rolled-back write never evicts.
- Lists aren't cached: the key space (filters × page × sort) is large and they're already fast (D10).
- In-process cache: each instance has its own copy (Redis is the multi-instance path).

**Flag**
- One conditional `UPDATE … WHERE flagged_for_review = FALSE` per ID in a JDBC batch. The update counts give exactly the newly flagged IDs, even under concurrency (D16).
- Already flagged or unknown IDs produce no event; a repeated request produces none (A2).
- Events are published after commit on the bounded `kafkaPublisher` executor (2 threads, queue 500); the response doesn't wait (D11, D26). Broker down → logged at ERROR with IDs; the fix is an outbox.
- No consumer of the flagged topic exists inside this app; downstream systems subscribe.

Event on `policy.flagged-for-review.v1` (key = `policyId`):

```json
{
  "eventId": "e15946e1-…", "eventType": "PolicyFlaggedForReview", "schemaVersion": 1,
  "occurredAt": "2026-12-05T05:33:31.919Z", "correlationId": "demo-flag-1",
  "payload": { "policyId": "1ecddcbe-…", "policyNumber": "POL-010473", "reason": "Premium unusually high" }
}
```

**Status change (consumer)**
- At-least-once delivery, effectively-once processing: `processed_event` is written in the same transaction as the update (A9). A racing duplicate hits the primary key and is logged as a duplicate.
- Key = `policyId` → per-policy ordering (D17).
- Same status → no-op (still recorded). Malformed JSON, unknown policy or invalid transition → DLT with a `dlt-reason` header, no retry. Transient errors and `@Version` conflicts → 3 retries (0.5 s, 1 s, 2 s), then the DLT.
- A status change never clears `flaggedForReview` (A11).

## 6. Policy status rules

```mermaid
stateDiagram-v2
    [*] --> PENDING
    PENDING --> ACTIVE: policy incepts
    PENDING --> CANCELLED: cancelled before start
    ACTIVE --> EXPIRED: reaches expiry
    ACTIVE --> CANCELLED: cancelled mid-term
    EXPIRED --> [*]
    CANCELLED --> [*]
    note right of CANCELLED
        EXPIRED and CANCELLED are terminal.
        Any other transition is rejected and the
        event goes to the DLT. Same status = no-op.
    end note
```

The BFF never changes a status by itself (no auto-expiry). Status is owned upstream (A13).

## 7. Data model

```mermaid
erDiagram
    POLICY {
        uuid id PK
        string policy_number UK "e.g. POL-010473"
        string policyholder_name "max 200"
        string line_of_business "PROPERTY, CASUALTY, A_AND_H, MARINE"
        string status "ACTIVE, EXPIRED, PENDING, CANCELLED"
        decimal premium_amount "1000 to 5000000"
        string currency "USD, SGD, HKD, AUD, JPY, THB"
        date effective_date
        date expiry_date "after effective_date"
        string region "8 APAC regions"
        string underwriter "max 100"
        boolean flagged_for_review "default false"
        timestamptz created_at
        timestamptz updated_at
        bigint version "optimistic lock, never in the API"
    }
    PROCESSED_EVENT {
        uuid event_id PK "eventId of a consumed Kafka event"
        timestamptz processed_at
    }
```

- **`policy`:** enums stored as VARCHAR with `CHECK` constraints. Indexed on `status`, `line_of_business`, `region`, `effective_date`, `expiry_date`, `flagged_for_review`, and unique `policy_number`.
- **`processed_event`:** consumed event IDs for idempotency. No FK to `policy`.
- **Liquibase** (`db/changelog/changes/`): `001` schema · `002` 240 seed rows (context `seed`, dates relative to today) · `003` `processed_event` · `004` ~100k rows (context `perf`). Applied changesets are never edited.

## 8. Cross-cutting concerns

| Concern | How | Where |
|---|---|---|
| Correlation ID | From `X-Correlation-Id` (if safe) or generated; in MDC, response header, errors and events; restored when consuming | `CorrelationIdFilter`, `PolicyStatusChangedListener` |
| Logging | JSON by default, plain text in the `local` profile. One line per request; the query string isn't logged (`q` may hold a name) | `logback-spring.xml`, `RequestLoggingFilter` |
| Errors | One `@RestControllerAdvice` for all errors, including Spring's 404/405/415 | `GlobalExceptionHandler` |
| Health | `/actuator/health` (incl. Kafka); readiness = database only (D20); liveness | `application.yml`, `KafkaHealthIndicator` |
| Cache visibility | `/actuator/caches`, `/actuator/metrics/cache.gets?tag=result:hit` | `CacheConfig` |
| Time | One UTC `Clock`, so the list and the summary agree; tests can fix time | `ClockConfig` |
| Messaging off | `MESSAGING_ENABLED=false` runs the API without Kafka | `MessagingConfig` |

## 9. Where to find things in the code

Under `src/main/java/com/chubb/apac/policy/`:

| To change… | Look at |
|---|---|
| An endpoint, parameter or field | `openapi/policies-api.yaml` first (regenerate), then `api/PolicyController`, `api/mapper/PolicyApiMapper` |
| Filter or search SQL | `infrastructure/persistence/PolicySpecifications` |
| Allowed sort fields | `domain/model/PolicySortField` |
| Summary contents | `service/PolicySummaryService`, `infrastructure/persistence/SpringDataPolicyRepository` |
| Cache TTL or size | `SUMMARY_CACHE_TTL`, `SUMMARY_CACHE_MAX_SIZE` → `infrastructure/cache/CacheConfig` |
| Flag logic | `service/PolicyFlaggingService`, `infrastructure/persistence/PolicyPersistenceAdapter` |
| Status transitions | `domain/model/PolicyStatus` |
| Event format or topics | `infrastructure/messaging/` (`EventEnvelope`, `KafkaTopics`), [EVENTS.md](EVENTS.md) |
| Retry or DLT | `infrastructure/messaging/MessagingConfig` |
| Schema | A new `db/changelog/changes/00N-….sql`, included from `db.changelog-master.yaml` |
| Error responses | `api/GlobalExceptionHandler` |

Tests mirror this layout: `*Test` = unit, `*IT` = integration on real PostgreSQL and Kafka.

**Try it:** `docker compose --profile tools up --build -d` → [Swagger UI](http://localhost:8080/swagger-ui.html) and [Kafka UI](http://localhost:8081) → run the [Bruno collection](../bruno/) or [DEMO.md](DEMO.md).
