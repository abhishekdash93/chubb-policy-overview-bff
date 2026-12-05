# How the Policy Overview BFF works: high-level design for new joiners

> Start here if you are new to the project. This page explains **what the service does, how a request travels from a client to the database and back, how the cache and Kafka fit in, and where to find each piece in the code**.
> The deeper references are [ARCHITECTURE.md](ARCHITECTURE.md) (layer rules, final decisions), [EVENTS.md](EVENTS.md) (event contracts), [NOTES.md](../NOTES.md) (every decision `Dn` and assumption `An` mentioned below) and the API contract [`policies-api.yaml`](../src/main/resources/openapi/policies-api.yaml).

## Contents

1. [The service in one minute](#1-the-service-in-one-minute)
2. [High-level design: the big picture](#2-high-level-design-the-big-picture)
3. [Inside the BFF: layers and components](#3-inside-the-bff-layers-and-components)
4. [The endpoints and their features](#4-the-endpoints-and-their-features)
5. [Flow 1: list and search policies](#5-flow-1-list-and-search-policies)
6. [Flow 2: the summary, cache hit and cache miss](#6-flow-2-the-summary-cache-hit-and-cache-miss)
7. [Flow 3: flag policies, then evict the cache and publish to Kafka](#7-flow-3-flag-policies-then-evict-the-cache-and-publish-to-kafka)
8. [Flow 4: consume a status change from Kafka](#8-flow-4-consume-a-status-change-from-kafka)
9. [Policy status rules](#9-policy-status-rules)
10. [Data model](#10-data-model)
11. [Cross-cutting concerns](#11-cross-cutting-concerns)
12. [Where to find things in the code](#12-where-to-find-things-in-the-code)
13. [Glossary](#13-glossary)
14. [Your first hour](#14-your-first-hour)

---

## 1. The service in one minute

Chubb APAC underwriters use a **Policy Overview Dashboard** (web and mobile) to browse insurance policies, spot the ones that need attention and see headline numbers for the portfolio. This repository is the **BFF (Backend-for-Frontend)**: the one backend those front-ends talk to. It:

- **serves policy data** shaped for the dashboard: a searchable, filterable, sortable, paged list; a single policy; and a portfolio summary for the headline tiles;
- **accepts one write**: flagging policies for review, in bulk;
- **tells other systems** when a policy is flagged, by publishing an event to Kafka;
- **listens to the system that owns policy status** (policy administration) and keeps its own copy of each policy's status up to date, from Kafka events.

It owns a PostgreSQL database, keeps the expensive summary in an in-memory cache, and is built **contract-first**: the OpenAPI YAML defines the API, and the Java interfaces are generated from it.

## 2. High-level design: the big picture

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

**How to read it, left to right:**

1. **Clients** call the REST API under `/api/v1`. In production they would go through an **API gateway** that handles TLS and authentication. The gateway isn't part of this service: the BFF assumes callers are already authenticated (A7).
2. Every request passes through two **filters**. One gives the request a correlation ID; the other logs one line when it finishes.
3. The **API layer** validates the input against the OpenAPI contract, maps it to domain types and calls a **service**.
4. **Services** hold the use cases. They talk only to **ports** (interfaces in the domain), never to JPA, Kafka or the cache directly.
5. **Infrastructure adapters** implement those ports. They're the only code that knows about PostgreSQL, Caffeine and Kafka.
6. **PostgreSQL** is the source of truth for this service. The **cache** holds only the computed summary. **Kafka** carries events out (flagged) and in (status changed). Events that can't be processed go to a **dead-letter topic (DLT)**.

## 3. Inside the BFF: layers and components

The code is split into four layers. **Dependencies point inward**: `api → service → domain ← infrastructure`. The domain depends on nothing, and an ArchUnit test (`LayeredArchitectureTest`) fails the build if anyone breaks this.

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

| Layer | Its job | Rule of thumb |
|---|---|---|
| `api` | Turn HTTP into domain calls and domain results into HTTP. Validation and error formatting | Thin: no business logic. Never touches infrastructure |
| `service` | One class per use case. Owns transactions (`@Transactional`) and caching (`@Cacheable`) | Talks only to domain ports |
| `domain` | Business objects and rules, e.g. which status transitions are allowed | No Spring, JPA, Jackson or Kafka imports |
| `infrastructure` | Database, cache, Kafka, web filters | The only place JPA entities and Kafka types exist |

The Kafka listener is an *inbound* adapter. It lives in `infrastructure` but plays the controller's role for events: it validates the message and calls a service.

## 4. The endpoints and their features

Base URL `http://localhost:8080`. Full contract: [`policies-api.yaml`](../src/main/resources/openapi/policies-api.yaml), also rendered at `/swagger-ui.html`.

| Endpoint | What it's for | Features |
|---|---|---|
| `GET /api/v1/policies` | The dashboard's policy grid | **Filtering**, **multi-select**, **date range**, **search**, **sorting**, **pagination**, **click-through filters**, validation |
| `GET /api/v1/policies/{id}` | The policy detail panel | Primary-key lookup, 404 when unknown, UUID validation |
| `PATCH /api/v1/policies/flag` | "Flag for review" on selected rows | **Bulk** (1–100 IDs), **partial success**, **idempotent**, optional `reason`, **cache eviction**, **Kafka event** |
| `GET /api/v1/policies/summary` | The headline tiles | **Aggregation in SQL**, **caching** (hit/miss), configurable "expiring soon" window, `generatedAt` freshness stamp |

### Feature details

| Feature | How it works | Example |
|---|---|---|
| **Filtering** | `status`, `lineOfBusiness`, `region` are enums. A value that isn't in the list is a 400, not an empty result (D15). Different filters are combined with AND | `?status=ACTIVE&region=SINGAPORE` |
| **Multi-select** | Repeat a parameter to OR its values (D18) | `?status=ACTIVE&status=PENDING` |
| **Date range** | `effectiveDateFrom` / `effectiveDateTo`, inclusive; `from` after `to` is a 400 (A8) | `?effectiveDateFrom=2026-01-01&effectiveDateTo=2026-06-30` |
| **Free-text search** | `q`, 2–100 characters, case-insensitive "contains" over policy number, policyholder name and underwriter (A5). `%` and `_` are escaped | `?q=marine`, `?q=pol-0104` |
| **Sorting** | `sort=field,direction`, exactly one field, direction required. Fields are whitelisted: `policyNumber`, `policyholderName`, `premiumAmount`, `effectiveDate`, `expiryDate`, `status`. Default `effectiveDate,desc`. `id` is always added as a tie-breaker, so pages never overlap (D9) | `?sort=premiumAmount,desc` |
| **Pagination** | Offset paging: `page` (from 0) and `size` (default 20, max 100). The response carries `page`, `size`, `totalElements`, `totalPages` (D8) | `?page=2&size=50` |
| **Click-through filters** | `flagged=true` and `expiringWithinDays=N` return exactly the rows behind the summary tiles (D22) | `?expiringWithinDays=30` |
| **Validation and errors** | Every error is an RFC 7807 `ProblemDetail` with `type`, `title`, `status`, `detail`, `instance`, `correlationId`, plus `errors[{field, message}]` for field errors | `?size=500` → 400 |
| **Bulk, partial-success flagging** | One request flags up to 100 policies. It always returns 200 with three lists: `flaggedIds` (newly flagged), `alreadyFlaggedIds` (no change), `notFoundIds`. A duplicate ID inside one request is a 400 (A2) | see flow 3 |
| **Idempotency** | Sending the same flag request twice changes nothing the second time and publishes no second event | |
| **Caching** | The summary is cached per `expiringWithinDays`, evicted after any committed change, with a 60 s TTL as a safety net (D10) | see flow 2 |
| **Events** | One Kafka event per newly flagged policy, published after the commit (D11) | see flow 3 |
| **Correlation ID** | Send `X-Correlation-Id` (letters, digits, `.`, `_`, `-`, up to 64 characters) or get a generated one. It comes back in the response header, in every log line, in error bodies and in Kafka events | `-H "X-Correlation-Id: demo-1"` |

**Status codes:** `200` success · `400` invalid input · `404` unknown policy (single GET only, A3) · `405` wrong method · `415` wrong content type · `500` unexpected error. All of them use the ProblemDetail shape.

## 5. Flow 1: list and search policies

`GET /api/v1/policies?status=ACTIVE&region=SINGAPORE&q=ltd&sort=premiumAmount,desc&page=0&size=20`

```mermaid
sequenceDiagram
    autonumber
    actor U as Mobile / web client
    participant F as Filters<br/>(correlation ID, request log)
    participant C as PolicyController<br/>+ PolicyApiMapper
    participant S as PolicyQueryService
    participant A as PolicyPersistenceAdapter<br/>+ PolicySpecifications
    participant DB as PostgreSQL<br/>table: policy

    U->>F: GET /api/v1/policies?status=...&q=...&sort=...&page=0&size=20
    F->>F: take or generate X-Correlation-Id, put it in the log context (MDC)
    F->>C: forward
    C->>C: validate against the contract (size 1-100, q 2-100 chars, enums, sort pattern)
    alt invalid input
        C-->>U: 400 ProblemDetail (field errors, correlationId)
    end
    C->>C: build PolicySearchCriteria + PageQuery, check sort field whitelist
    C->>S: search(criteria, page)
    S->>A: PolicyRepository.search(...) [read-only transaction]
    A->>A: compose a JPA Specification from the non-empty filters only
    A->>DB: SELECT ... WHERE status IN (...) AND region IN (...)<br/>AND (lower(policy_number) LIKE ... OR ...)<br/>ORDER BY premium_amount DESC, id LIMIT 20 OFFSET 0
    DB-->>A: rows for this page
    A->>DB: SELECT count(*) ... same WHERE
    DB-->>A: totalElements
    A-->>S: PageResult of domain Policy records
    S-->>C: PageResult
    C-->>U: 200 { content: [...], page, size, totalElements, totalPages }
    F->>F: log "http request method=GET path=/api/v1/policies status=200 durationMs=..."
```

**Why it's fast:** an index on every filter and sort column; the page size is capped at 100; and `open-in-view=false` means a database connection is held only during the service call, so a pool of 10 connections can serve 50 concurrent users. **Known limit:** `LIKE '%text%'` can't use a B-tree index, so search scans the table; a trigram index is the scale path ([PERFORMANCE.md](PERFORMANCE.md)).

`GET /api/v1/policies/{id}` follows the same path with a single primary-key lookup. An unknown ID becomes `PolicyNotFoundException` → **404 ProblemDetail**.

## 6. Flow 2: the summary, cache hit and cache miss

`GET /api/v1/policies/summary?expiringWithinDays=30`

```mermaid
sequenceDiagram
    autonumber
    actor U as Mobile / web client
    participant C as PolicyController
    participant K as Cache proxy<br/>(@Cacheable)
    participant CA as Caffeine cache<br/>policySummary
    participant S as PolicySummaryService
    participant DB as PostgreSQL

    U->>C: GET /api/v1/policies/summary?expiringWithinDays=30
    C->>K: getSummary(30)
    K->>CA: lookup key 30
    alt CACHE HIT (computed less than 60 s ago, no write since)
        CA-->>K: cached PolicySummary
        Note over K,CA: no transaction, no DB connection, no log line<br/>metric cache.gets{result=hit} +1
    else CACHE MISS (first call, after an eviction, or TTL expired)
        CA-->>K: not found
        K->>S: getSummary(30) [read-only transaction]
        Note over S: log "summary cache MISS – computing (expiringWithinDays=30)"
        S->>DB: SELECT status, count(*) ... GROUP BY status
        S->>DB: SELECT line_of_business, currency, sum(premium_amount) ... GROUP BY both
        S->>DB: SELECT count(*) WHERE status='ACTIVE' AND expiry_date BETWEEN today AND today+30
        S->>DB: SELECT count(*) WHERE flagged_for_review = true
        DB-->>S: 4 small result sets
        S-->>K: PolicySummary (generatedAt = now)
        K->>CA: store under key 30
        Note over K,CA: metric cache.gets{result=miss} +1
    end
    K-->>C: PolicySummary
    C-->>U: 200 { countsByStatus, premiumByLineOfBusiness, expiringSoon, flaggedCount, generatedAt }
```

**What's cached and why only this:** the summary is computed from the whole table by four aggregate queries, and every dashboard load asks for it, so it's worth caching. List pages are not cached: the key would be every combination of filters, page and sort, so the hit rate would be low, and they're already fast (D10).

**When the cache is cleared:**

| Trigger | When exactly |
|---|---|
| A flag request that **newly** flags at least one policy | After the database transaction commits |
| A status change consumed from Kafka that actually changed a status | After the database transaction commits |
| Time | 60 s after the entry was written (TTL), as a safety net for changes made outside the app |

Eviction happens **after commit**, so a rolled-back write never clears the cache. The whole cache (every window) is cleared, because any change can affect any window. `generatedAt` in the response tells the client how old the figures are. The cache is in-process: with several instances, each has its own copy (Redis is the multi-instance path).

## 7. Flow 3: flag policies, then evict the cache and publish to Kafka

`PATCH /api/v1/policies/flag` with body `{"policyIds":[A, B, C], "reason":"Premium unusually high"}`, where A isn't flagged yet, B is already flagged and C doesn't exist.

```mermaid
sequenceDiagram
    autonumber
    actor U as Mobile / web client
    participant C as PolicyController
    participant S as PolicyFlaggingService
    participant DB as PostgreSQL<br/>table: policy
    participant TX as Transaction<br/>after-commit hooks
    participant CA as Caffeine cache
    participant EX as kafkaPublisher executor<br/>(2 threads, queue 500)
    participant K as Kafka<br/>policy.flagged-for-review.v1
    participant D as Downstream consumers

    U->>C: PATCH /flag {policyIds:[A,B,C], reason}
    C->>C: validate body (1-100 IDs, UUIDs, no nulls, reason max 500)
    C->>S: flag(ids, reason)
    S->>S: duplicate IDs in the request? → 400
    rect rgb(238, 249, 240)
    Note over S,DB: one database transaction
    S->>DB: JDBC batch, one statement per ID:<br/>UPDATE policy SET flagged_for_review=TRUE, version=version+1, updated_at=now<br/>WHERE id=? AND flagged_for_review=FALSE
    DB-->>S: update counts [1, 0, 0] → only A is newly flagged
    S->>TX: register "evict summary cache"
    S->>DB: SELECT id WHERE id IN (B, C) → B exists, C doesn't
    S->>DB: SELECT policy_number for A (for the event)
    S->>TX: register "publish events for A" (event built now, with the correlation ID)
    end
    TX->>TX: COMMIT
    TX->>CA: clear policySummary (log "summary cache evicted")
    TX->>EX: hand over one PublishBatchTask
    C-->>U: 200 {flaggedIds:[A], alreadyFlaggedIds:[B], notFoundIds:[C]}
    Note over U,C: the response doesn't wait for Kafka
    EX->>K: send key=A, PolicyFlaggedForReview event
    Note over EX,K: log "published PolicyFlaggedForReview eventId=… policyId=A"
    K-->>D: consumed by other systems (review workflow, notifications, audit)
```

**Key ideas:**

- **Exactly which IDs changed:** each conditional UPDATE reports 1 or 0 rows, so the service knows precisely which policies were *newly* flagged. Under concurrency, the row lock makes a second writer see `TRUE` and update 0 rows, so a policy is never reported as newly flagged twice (D16).
- **Events only for real changes:** B and C produce no event, and a repeated request produces none (A2).
- **After commit, off the request thread:** a rolled-back flag never publishes a phantom event, and a slow or down Kafka never slows the HTTP response (D11, D26).
- **Known gap:** if Kafka is down at that moment, the event is lost and logged at ERROR with its IDs. The fix would be a *transactional outbox*: write the event to a table in the same transaction and relay it later.

**Who consumes the flagged topic?** No one inside this application. The BFF announces the fact; other systems (a review workflow, notifications, audit) subscribe. In the demo you see the message in Kafka UI.

The event on the topic (key = `policyId`):

```json
{
  "eventId": "e15946e1-…", "eventType": "PolicyFlaggedForReview", "schemaVersion": 1,
  "occurredAt": "2026-12-05T05:33:31.919Z", "correlationId": "demo-flag-1",
  "payload": { "policyId": "1ecddcbe-…", "policyNumber": "POL-010473", "reason": "Premium unusually high" }
}
```

## 8. Flow 4: consume a status change from Kafka

The **policy administration system** owns a policy's status (ACTIVE, EXPIRED, …). When it changes a status, it publishes `PolicyStatusChanged` to `policy.status-changed.v1`, keyed by `policyId`. The BFF consumes it to keep its own copy current.

```mermaid
sequenceDiagram
    autonumber
    participant UP as Policy admin system<br/>(upstream)
    participant K as Kafka<br/>policy.status-changed.v1
    participant L as PolicyStatusChangedListener<br/>(consumer group policy-overview-bff)
    participant S as PolicyStatusChangeService
    participant DB as PostgreSQL<br/>processed_event + policy
    participant CA as Caffeine cache
    participant DLT as Kafka<br/>policy.status-changed.v1.DLT

    UP->>K: key=policyId, {eventId, newStatus, ...}
    K->>L: deliver (at least once)
    alt malformed JSON
        L->>DLT: error handler: original bytes + dlt-reason "malformed payload" (no retry)
    else valid envelope
        L->>S: apply(eventId, policyId, newStatus)
        rect rgb(238, 249, 240)
        Note over S,DB: one database transaction
        S->>DB: SELECT processed_event WHERE event_id = ?
        alt already processed (redelivery)
            S-->>L: DUPLICATE → log "duplicate event skipped"
        else first time
            S->>DB: INSERT processed_event(event_id) ← recorded first
            S->>DB: load policy (JPA entity, with @Version)
            alt unknown policy
                S-->>L: PolicyNotFoundException → rollback
                L->>DLT: error handler: event + dlt-reason (no retry)
            else same status as now
                S-->>L: NO_OP (event recorded, nothing changed)
            else transition not allowed (e.g. CANCELLED → ACTIVE)
                S-->>L: InvalidStatusTransitionException → rollback
                L->>DLT: error handler: event + dlt-reason (no retry)
            else allowed transition
                S->>DB: UPDATE policy SET status=?, updated_at=?, version=version+1 WHERE id=? AND version=?
                S->>DB: COMMIT
                S->>CA: after commit: clear policySummary
                S-->>L: APPLIED → log "status change applied"
            end
        end
        end
    end
    Note over L,DLT: transient errors (DB down, version conflict): retry 3 times (0.5 s, 1 s, 2 s), then the DLT
    Note over L,DB: two consumers racing on one event: the second INSERT hits the primary key,<br/>its transaction rolls back and the listener logs it as a duplicate
```

**Key ideas:**

- **At-least-once delivery, effectively-once processing:** Kafka may deliver a message twice. The `processed_event` table remembers every handled `eventId` in the **same transaction** as the update, so the effect happens once.
- **Ordering:** events are keyed by `policyId`, so all events for one policy land in the same partition and arrive in order (D17).
- **Bad events don't block the topic:** they're parked in the **DLT** with a `dlt-reason` header, and the consumer moves on.
- **Optimistic locking:** the update goes through the JPA entity's `version` column. A concurrent write causes a conflict, which is retried (D16).
- **The review flag is untouched:** a status change never clears `flaggedForReview` (A11).

## 9. Policy status rules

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

The BFF never changes a status on its own, e.g. it doesn't expire policies on their expiry date: status is owned upstream (A13). "Expiring soon" always checks `expiry_date >= today`, so it's correct either way.

## 10. Data model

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

- **`policy`**: one row per policy, the 14 business fields plus `version`. Enums are stored as text with `CHECK` constraints. Indexes: `status`, `line_of_business`, `region`, `effective_date`, `expiry_date`, `flagged_for_review`, plus unique `policy_number`.
- **`processed_event`**: the consumer's memory of handled event IDs (idempotency). It isn't linked to `policy` by a foreign key.
- **Schema changes** are Liquibase formatted-SQL files in `src/main/resources/db/changelog/changes/`, applied in order at startup: `001` schema, `002` 240 seed policies (context `seed`), `003` `processed_event`, `004` ~100k rows for load tests (context `perf`, off by default). Never edit an applied file; add a new one.
- **Seed data** is deterministic (same IDs every time) with dates relative to the day the database is created. `docker compose down -v` gives you a fresh copy.

## 11. Cross-cutting concerns

| Concern | How | Where |
|---|---|---|
| **Correlation ID** | Taken from `X-Correlation-Id` (if safe) or generated. Put in the log context, the response header, error bodies and Kafka events; restored from the event when consuming | `CorrelationIdFilter`, `PolicyStatusChangedListener` |
| **Logging** | One JSON object per line (default) or plain text (`local` profile). One `http request …` line per request. The query string is **not** logged, because `q` can contain a policyholder name | `logback-spring.xml`, `RequestLoggingFilter` |
| **Errors** | One `@RestControllerAdvice` turns every exception, including Spring's own 404, 405 and 415, into an RFC 7807 ProblemDetail | `GlobalExceptionHandler` |
| **Health** | `/actuator/health` (all components, Kafka included), `/health/readiness` (database only, so a Kafka outage doesn't take the API out of rotation, D20), `/health/liveness` | `application.yml`, `KafkaHealthIndicator` |
| **Cache visibility** | `/actuator/caches`, `/actuator/metrics/cache.gets?tag=result:hit` | `CacheConfig` |
| **Time** | One UTC `Clock` bean decides "today" for every service, so the list and the summary agree, and tests can fix time | `ClockConfig` |
| **Configuration** | Environment variables with safe local defaults; see the README table | `application.yml`, `.env.example` |
| **Messaging off switch** | `MESSAGING_ENABLED=false` runs the API with no Kafka at all | `MessagingConfig` |

## 12. Where to find things in the code

All Java code is under `src/main/java/com/chubb/apac/policy/`.

| I want to… | Look at |
|---|---|
| Add or change an endpoint, parameter or field | `src/main/resources/openapi/policies-api.yaml` first, then rebuild (interfaces regenerate), then `api/PolicyController` and `api/mapper/PolicyApiMapper` |
| Change how filtering or search builds SQL | `infrastructure/persistence/PolicySpecifications` |
| Allow a new sort field | `domain/model/PolicySortField` |
| Change what the summary contains | `service/PolicySummaryService`, `infrastructure/persistence/SpringDataPolicyRepository` |
| Change cache TTL or size | `SUMMARY_CACHE_TTL`, `SUMMARY_CACHE_MAX_SIZE` → `infrastructure/cache/CacheConfig` |
| Change the flag logic | `service/PolicyFlaggingService`, the JDBC batch in `infrastructure/persistence/PolicyPersistenceAdapter` |
| Change allowed status transitions | `domain/model/PolicyStatus` |
| Change the event format or topics | `infrastructure/messaging/` (`EventEnvelope`, `KafkaTopics`) and [EVENTS.md](EVENTS.md) |
| Change retry or DLT behaviour | `infrastructure/messaging/MessagingConfig` |
| Change the database schema | Add `src/main/resources/db/changelog/changes/00N-….sql` and include it in `db.changelog-master.yaml` |
| See how an error is turned into a response | `api/GlobalExceptionHandler` |

Tests mirror this layout under `src/test/java`: `*Test` are fast unit tests, `*IT` are integration tests on real PostgreSQL and Kafka (Testcontainers).

## 13. Glossary

| Term | Meaning |
|---|---|
| **BFF** | Backend-for-Frontend: a backend shaped for one front-end's needs, rather than a general-purpose API |
| **Contract-first** | The OpenAPI YAML is written first and the Java interfaces are generated from it, so code and contract can't drift |
| **Port / adapter** | A port is an interface in the domain (what the service needs); an adapter is the infrastructure class that implements it (how) |
| **ProblemDetail (RFC 7807)** | The standard JSON shape for HTTP errors |
| **Correlation ID** | An ID that follows one request through logs, errors and events |
| **Cache hit / miss** | Hit: answer served from memory. Miss: computed from the database, then stored |
| **Eviction** | Removing cached entries so the next request recomputes them |
| **TTL** | Time-to-live: how long a cache entry may be served before it's recomputed |
| **After commit** | Work deferred until the database transaction has succeeded |
| **Topic / partition / key** | A Kafka topic is a named stream, split into partitions. Messages with the same key always go to the same partition, so they stay in order |
| **Consumer group** | The set of app instances sharing the work of reading a topic |
| **At-least-once / effectively-once** | Kafka may deliver a message more than once; recording processed IDs makes the *effect* happen once |
| **DLT** | Dead-letter topic: where messages that can't be processed are parked, with the reason, for inspection |
| **Optimistic locking** | Each row has a `version`; an update only succeeds if the version is unchanged since it was read |
| **Liquibase changeset** | One versioned, ordered database change, applied once and tracked in a history table |
| **Transactional outbox** | A pattern to guarantee event publishing by writing the event to a table in the same transaction (not built here) |

## 14. Your first hour

1. **Run it:** `docker compose --profile tools up --build -d`, then open http://localhost:8080/swagger-ui.html and http://localhost:8081 (Kafka UI).
2. **Click through the API:** open the [Bruno collection](../bruno/) (`local` environment) and run folders 01–05. Each request has a Docs tab explaining the feature.
3. **Watch the flows above happen:** follow [DEMO.md](DEMO.md) with `docker compose logs -f app` open. You'll see the cache MISS, the eviction, the published event and the consumed status change.
4. **Read the code in request order:** `PolicyController` → `PolicyQueryService` → `PolicyPersistenceAdapter` → `PolicySpecifications`.
5. **Run the tests:** `./mvnw clean verify` (needs Docker), then open `target/site/jacoco/index.html`.
6. **Read why things are the way they are:** [NOTES.md](../NOTES.md). Every `Dn` and `An` referenced above is explained there, with the alternative that was rejected.
