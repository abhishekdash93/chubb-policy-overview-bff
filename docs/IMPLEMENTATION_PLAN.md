# Implementation Plan

**Time is not a planning constraint** for this submission. Scope is set by quality: every phase below is required (caching and Kafka included, decision D13). Work phase by phase, and don't start the next phase until the current one's **definition of done** is met.

**Priority order** follows the scoring: planning and architecture (30 pts) → data and integration (12) → API design (10) → tests (8) → completeness (5).

| # | Phase | Scoring areas | Prompt file |
|---|---|---|---|
| 0 | Plan and decide | Planning (15) | `prompts/00-plan.md` |
| 1 | Scaffold, layer skeleton, **Java 25 toolchain spike** | Clean arch (15) | `prompts/01-scaffold.md` |
| 2 | OpenAPI contract + code generation | API design (10) | `prompts/02-openapi.md` |
| 3 | Schema, migrations, 200+ seed rows | Data (12) | `prompts/03-database.md` |
| 4 | Domain, service, persistence adapter | Clean arch, Data | `prompts/04-core-features.md` |
| 5 | API layer, errors, cross-cutting concerns | API design, Prod-ready | `prompts/05-api-crosscutting.md` |
| 6 | Tests: unit, integration, architecture | Tests (8) | `prompts/06-tests.md` |
| 7 | Docker Compose + performance check | Prod-ready, Perf | `prompts/07-docker-perf.md` |
| 8 | Caching with invalidation | Data & integration, Arch | `prompts/08-cache.md` |
| 9 | Kafka producer + idempotent consumer + DLT | Data & integration (12) | `prompts/09-kafka.md` |
| 10 | Docs, demo script, README, journal, final review | Planning, Docs | `prompts/10-finalize.md` |

---

## Phase details and definition of done

### Phase 0: Plan and decide
- Read `docs/REQUIREMENTS.md` end to end.
- Confirm or adjust the decisions in `NOTES.md` (stack, DB, migration tool, codegen approach, mapping, cache, sort format).
- Write the assumptions list (for example: what "expiring soon" means, whether flagging is idempotent, and the flag response shape).
- **Done when:** `NOTES.md` has the decisions and assumptions filled in, including the "Phase 0 review" table, and is committed **before any code**. (This commit is evidence of upfront planning.)

### Phase 1: Scaffold
- Spring Boot 3.5.x Maven project, Java 25, package `com.chubb.apac.policy`, empty `api/service/domain/infrastructure` packages, `.gitignore`, `.env.example`, Maven wrapper.
- **Toolchain spike first:** a throwaway one-path OpenAPI spec run through `openapi-generator`, plus JaCoCo on a dummy test, a Testcontainers smoke test (Docker Engine 29 compatibility) and a Mockito test (`-javaagent` in the Surefire `argLine`), on Java 25, with every plugin version pinned. Remove the spike once it passes. This de-risks Java 25 + Windows before real work.
- Pre-pull the PostgreSQL and Kafka images.
- **Done when:** the spike passed (and was removed) and `./mvnw verify` passes. (Actuator health requires a datasource, which isn't added until phase 3; relax to "application starts and compilation succeeds".)

### Phase 2: OpenAPI contract
- `src/main/resources/openapi/policies-api.yaml`: four paths, schemas (`Policy`, `PolicyPage`, `FlagPoliciesRequest`, `FlagPoliciesResponse`, `PolicySummary`, `StatusCount`, `PremiumTotal`, `Problem`), enums (`PolicyStatus`, `LineOfBusiness`, `Region`, `Currency`), multi-value filters (D18), `flagged` and `expiringWithinDays` list filters (D22), default sort `effectiveDate,desc` (D9), parameter validation (min/max, formats; `policyIds` is a `List` without `uniqueItems`, see A2), 400/404/500 responses, and examples.
- Wire `openapi-generator-maven-plugin` to generate interfaces and models into `target/generated-sources`.
- springdoc Swagger UI points to the static spec.
- **Done when:** the build generates `PoliciesApi` and the Swagger UI renders the spec.

### Phase 3: Database
- Docker PostgreSQL service (`postgres:17-alpine`, `pg_isready` healthcheck). Liquibase master changelog `db/changelog/db.changelog-master.yaml` including `changes/001-create-policy-table.sql` (formatted SQL, with a rollback): the 14 business columns + a technical `version BIGINT NOT NULL DEFAULT 0` (D16), and CHECK constraints for every enum (including region and currency, D15). Indexes (status, line_of_business, region, effective_date, expiry_date, flagged_for_review, and a unique policy_number).
- Seed: `changes/002-seed-policies.sql` with `context:seed`, generated once by a small, committed script with a fixed random seed. Every status, LoB, region and currency is covered, with ≥ 200 rows. Region → currency mapping follows A6. Dates are relative to `CURRENT_DATE` (D24). A separate `changes/004-perf-data.sql` (`context:perf`) generates ~100k rows for load testing (D25). `spring.liquibase.contexts` defaults to `seed` locally and is overridable via env var.
- **Done when:** the app starts against the container, `DATABASECHANGELOG` shows both changesets, and `SELECT COUNT(*)` returns ≥ 200, with every enum value present.

### Phase 4: Core features
- Domain models and ports, the JPA entity (with `@Version`), the Spring Data repository with `JpaSpecificationExecutor`, and an adapter. **Hand-written mappers** (D14).
- Services:
  - `PolicyQueryService`: search (filters + `q` + page/sort) and getById.
  - `PolicyFlaggingService`: bulk flag via **batched per-ID conditional UPDATEs** (D16). Returns `flaggedIds` / `alreadyFlaggedIds` / `notFoundIds` (A2). Only `flaggedIds` will produce events (phase 9).
  - `PolicySummaryService`: counts by status, premium totals by LoB (note mixed currencies — see NOTES), expiring within N days (default 30).
- Summary aggregation happens **in the database** (GROUP BY queries), not by loading all rows into memory.
- **Done when:** the service unit tests are green.

### Phase 5: API and cross-cutting concerns
- Controllers implement the generated interfaces. Mappers sit at the boundary.
- `GlobalExceptionHandler` returns `ProblemDetail` for validation, not-found, bad sort field and unexpected errors.
- Correlation-ID filter, JSON logging, request logging (method, path, status, duration), actuator health groups.
- **Done when:** every endpoint works via Swagger UI and errors return clean `ProblemDetail` bodies.

### Phase 6: Tests
- Unit: services (Mockito), mappers, specification builder.
- Slice: `@WebMvcTest` for controllers (validation, status codes, error shape).
- Integration: `@SpringBootTest` + Testcontainers PostgreSQL, using **singleton containers** shared through an abstract base class (D12), hitting real endpoints against the seeded DB.
- Architecture: ArchUnit rule that `domain` depends on nothing in Spring/JPA/infrastructure, and `service` doesn't depend on `infrastructure` or `api`.
- JaCoCo report. Target ≥ 80% line coverage on `service` and `domain`.
- **Done when:** `./mvnw verify` is green and the coverage report is generated.

### Phase 7: Docker and performance
- Multi-stage `Dockerfile` (build on `maven:3-eclipse-temurin-25` → `eclipse-temurin:25-jre`, non-root user).
- `docker-compose.yml`: `db` (with healthcheck), `app` (depends_on db healthy), and later `kafka`.
- `perf/policies-load.js` k6 script: 50 VUs for 60 s (plus a 10 s ramp-up), hitting list (with filters, including `q`) and detail, with thresholds `p(95)<300`, against `LIQUIBASE_CONTEXTS=seed,perf` (~100k rows, D25).
- **Done when:** `docker compose up --build` gives a working API on `localhost:8080`, and the k6 thresholds pass. Paste the k6 summary into `docs/PERFORMANCE.md`.

### Phase 8: Caching
- Cache `policySummary` with Caffeine plus a TTL. List pages are **not** cached: they have high key cardinality and are already fast, so there's little gain for the staleness risk (decision to record).
- **Invalidation:** evict `policySummary` on a successful flag operation and on a consumed status-change event. TTL is the safety net.
- Document the multi-instance trade-off (a local cache goes stale across pods, so Redis would be next).
- **Demo hooks:** an INFO log `summary cache MISS – computing` inside the cached method, plus actuator `caches` and `metrics` (`cache.gets` hit/miss).
- **Done when:** a test proves hit-then-evict, and the demo steps in `docs/DEMO.md` work.

### Phase 9: Kafka
- Topic `policy.flagged-for-review.v1`: a producer publishes **one event per newly flagged policy** (not for `alreadyFlaggedIds`), keyed by `policyId`, after the DB commit (`@TransactionalEventListener(AFTER_COMMIT)`).
- Topic `policy.status-changed.v1`: a consumer applies status changes according to the **transition table and error rules in A9** (invalid transition, unknown policy or malformed payload → non-retryable → DLT; transient errors and optimistic-lock conflicts → 3 retries with backoff → DLT; same status → no-op).
- Event envelope: `eventId` (UUID), `eventType`, `occurredAt`, `schemaVersion`, `correlationId`, `payload`. Documented in `docs/EVENTS.md`.
- Topics declared as `NewTopic` beans, broker auto-create off, DLT = `<topic>.DLT` (D21). Kafka is not in the readiness group (D20).
- **Idempotency (A9):** a `processed_event` table (Liquibase `changes/003-create-processed-event.sql`, eventId PK). An existence check skips ordinary duplicates; otherwise the row is inserted first, in the same transaction as the update. On a race, the PK violation rolls the transaction back and the listener treats it as a duplicate (logged, acknowledged, no retry, no DLT).
- **Publishing (D26):** `@Async` on a bounded executor, short producer timeouts, and stop after the first failed send in a batch.
- Testcontainers Kafka ITs (singleton container): newly flagged → events, already flagged → none; duplicate event → applied once; invalid transition → DLT; bad payload → DLT.
- **Demo hooks:** a Kafka UI container under compose profile `tools` (port 8081), plus copy-paste `docker compose exec kafka …` commands in `docs/DEMO.md` to watch flagged events and to send (and re-send) a status-change event.
- **Done when:** the ITs are green and the demo steps work end to end from `docker compose up --build`.

### Phase 10: Finalise
- README: Overview · Architecture (Mermaid diagram) · Setup (one command) · API reference · Testing · Trade-offs · What I'd do next.
- Review `NOTES.md`, `docs/ARCHITECTURE.md` and `.claude/ai-journal.md`, and make sure every `TODO(dev)` is filled in **by you**.
- Fresh-clone test: `git clone <your GitHub URL> /tmp/check` → `cd /tmp/check` → `docker compose up --build` → hit the endpoints. Must work with no manual steps.
- Re-run k6 against the full stack (cache and Kafka on) and update `docs/PERFORMANCE.md`.
- `docs/DEMO.md`: the exact demo script (core endpoints, cache hit/evict, Kafka produce/consume/duplicate).
- Check that no secrets are committed and there are no stray files in the root.
- Final push to GitHub; check on github.com that the README renders and the Mermaid diagrams display.

---

## Suggested commit sequence (one or two commits per phase; Claude commits **and pushes** after you approve)

```
docs: add requirements, plan and initial decisions
build: verify Java 25 toolchain (openapi-generator, JaCoCo)
chore: scaffold Spring Boot project with layered packages
feat(api): define OpenAPI contract for policy endpoints
build: generate server interfaces from OpenAPI spec
feat(db): add Liquibase changelog with policy schema and indexes
feat(db): seed 200+ realistic APAC policy records (seed context)
feat(domain): add policy model, search criteria and repository port
feat(persistence): implement JPA adapter with dynamic specifications
feat(service): implement policy search, flagging and summary use cases
feat(api): implement controllers and RFC7807 error handling
feat(observability): add correlation IDs, JSON logging and health groups
test: add service unit tests, controller slice tests and ArchUnit rules
test: add Testcontainers integration tests for policy endpoints
build: add Dockerfile and docker-compose for one-command startup
perf: add k6 load test and record p95 results
feat(cache): cache policy summary with eviction on flag and status change
feat(messaging): publish policy-flagged events after commit
feat(messaging): consume status changes idempotently with transition rules and DLT
docs: add demo script for cache and event flows
docs: finalise README, architecture notes and AI journal
```
