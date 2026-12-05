# AI Working Journal

> Shared with the examiner. The panel scores **how you directed, challenged and overrode** the AI, not whether you used it.
> One entry per meaningful interaction (at least one per phase). Keep the verdicts honest and in your own words.
> Full prompt texts live in `prompts/`.

## Summary

| Phase | Accepted | Challenged | Overrode |
|---|---|---|---|
| 0 Plan | 39 | 2 | 2 |
| 1 Scaffold | 4 | 0 | 0 |
| 2 OpenAPI | 4 | 0 | 0 |
| 3 Database | 6 | 0 | 0 |
| 4 Core | 5 | 0 | 0 |
| 5 API/cross-cutting | 6 | 0 | 0 |
| 6 Tests | 6 | 0 | 0 |
| 7 Docker/perf | 5 | 0 | 1 |
| 8 Caching | 6 | 0 | 0 |
| 9 Kafka | | | |
| 10 Finalise | | | |

> Phases 1–8: counts drafted by Claude from the ✅/⚠️/❌ bullets in each entry. Check them when you reword the entries.

---

## Entry template (copy for each entry)

### [Phase N] Short title
- **Prompt:** `prompts/NN-xxx.md` (or a one-line summary of an ad-hoc prompt)
- **What Claude proposed:** 1–3 lines
- **Verdict:** ✅ Accepted / ⚠️ Challenged / ❌ Overrode
- **Why:** your reasoning, in 1–3 lines
- **Outcome / files touched:** …

---

## Example entries (replace with real ones)

### [Phase 4] JPA annotations on the domain model
- **Prompt:** `prompts/04-core-features.md`
- **What Claude proposed:** Put `@Entity` directly on `Policy` in `domain/model` to avoid a separate entity and mapper.
- **Verdict:** ❌ Overrode
- **Why:** That leaks persistence into the domain, which the brief explicitly forbids. I asked for a separate `PolicyEntity` in `infrastructure/persistence` plus a mapper.
- **Outcome / files touched:** `PolicyEntity.java`, `PolicyEntityMapper.java`

### [Phase 4] Summary aggregation in memory
- **Prompt:** ad-hoc: "implement summary"
- **What Claude proposed:** `findAll()` then stream-group in Java.
- **Verdict:** ⚠️ Challenged
- **Why:** That's O(n) memory and slow at real volumes. I asked for GROUP BY projections; Claude produced three JPQL queries.
- **Outcome / files touched:** `SpringDataPolicyRepository.java`

---

## Entries

### [Phase 0] Plan review — scope, consistency and concurrency
> Draft: reword it in your own voice before committing.
- **Prompt:** `prompts/00-plan.md`, then `prompts/00a-apply-decisions.md`
- **What Claude proposed:** flagged a budget conflict and proposed cutting the Kafka UI and DLT, shortening k6 and merging phases 5+6; raised gaps (currency for MY/ID/PH, undefined consumer rules, no optimistic locking, unrecorded mapping choice); suggested `alreadyFlaggedIds`, bounded `days`, singleton containers, a Region enum, a Java 25 codegen spike, multi-value filters; dropped `reason` from the flag request.
- **Verdict:** ⚠️ Mixed. Accepted most of it, overrode the scope cuts and `reason`, and challenged the stale-event idea.
- **Why:**
  - ❌ Scope cuts: time isn't a constraint here; the DLT and Kafka UI are part of how I demonstrate reliability.
  - ⚠️ Stale-event check against `updatedAt`: wrong signal, because `updatedAt` also changes on flag, so valid events would be dropped. I used per-key ordering + a transition table instead (D17, A9).
  - ✅ Optimistic locking: accepted and extended. My first idea was one bulk conditional UPDATE; on the re-check Claude pointed out it only returns a total count, not *which* IDs changed. Switched to batched per-ID conditional UPDATEs: still atomic, still portable, and each count tells me exactly which IDs were newly flagged (D16).
  - ✅ Re-check also caught: no visible effect of evicting on flag (→ `flaggedCount`, D19), `uniqueItems` silently dropping duplicates (→ `List` + 400), unstable paging (→ `id` tie-breaker, D9), untraceable lost events (→ ERROR log, D11). Open questions decided as A10–A12, D20, D21.
  - ✅ Third pass: relative seed dates (D24), a 100k-row `perf` context so p95 means something (D25), short Kafka producer timeouts so a broker outage can't stall HTTP (D26), click-through filters (D22), insert-first idempotency.
  - ⚠️ Challenged: Claude suggested silently de-duplicating flag IDs. I kept the 400: idempotency is about repeating a request, and a duplicate inside one request is a front-end bug worth surfacing (A2).
  - ✅ Final re-check caught two flaws in my own fixes: per-send timeouts still add up to ~200 s for 100 IDs (→ `@Async` bounded publisher, stop after the first failure, D26), and a PK violation aborts a Postgres transaction, so it can't be skipped inside it (→ existence check + roll back and treat as duplicate outside the transaction, A9).
  - ✅ Region enum: accepted, and applied to Currency too (D15). ✅ Hand-written mappers (D14), singleton containers (D12), toolchain spike (phase 1).
  - ❌ Dropped `reason`: kept it as optional; it's useful context in the event.
- **Outcome / files touched:** `NOTES.md` (D1–D26, A1–A13, Phase 0 review table), `CLAUDE.md`, `docs/IMPLEMENTATION_PLAN.md`, `docs/EVENTS.md`, `docs/DEMO.md`, `prompts/01–10`

### [Phase 1] Java 25 toolchain spike and scaffold
> Draft by Claude: Verdict and Why drafted from the decisions recorded in this entry. Reword them in your own voice and resolve any TODO(dev) before sharing.
- **Prompt:** `prompts/01-scaffold.md`
- **What Claude proposed:** Ran a throwaway spike first (one-path spec through openapi-generator 7.28.0, JaCoCo 0.8.16, Surefire/Failsafe 3.5.6, Testcontainers 1.21.4 against Docker 29, Mockito 5.17 as `-javaagent`), all green on Java 25 with no override needed, then deleted it. Added `-Xshare:off` to the test `argLine` to silence the class-sharing warning the Mockito agent causes. Scaffolded on Spring Boot 3.5.16 with a Maven 3.9.16 wrapper (SHA-256 pinned), layered packages with `package-info.java`, DataSource auto-config excluded until phase 3, and a smoke test that `/actuator/health` is UP without a DB. Also checked ArchUnit 1.5.1 against Java 25 bytecode with a temporary test (deleted). Untracked `.idea/.gitignore`, which the first commit included.
- **Verdict:** ✅ Accepted
- **Why:**
  - ✅ Spike before the scaffold: it proved the riskiest part (Java 25 with openapi-generator, JaCoCo, Testcontainers, the Mockito agent and ArchUnit) on throwaway code before anything depended on it, as planned in Phase 0.
  - ✅ `-Xshare:off` in the test `argLine`: it only silences the class-sharing warning the Mockito agent causes; no change in behaviour.
  - ✅ Pinned plugin versions and a SHA-256-pinned Maven wrapper: a fresh clone builds the same way.
  - ✅ Untracking `.idea/.gitignore`: IDE files don't belong in the repo (CLAUDE.md).
- **Outcome / files touched:** `pom.xml`, `mvnw`, `mvnw.cmd`, `.mvn/wrapper/maven-wrapper.properties`, `.gitignore`, `.env.example`, `src/main/resources/application.yml`, `PolicyOverviewBffApplication.java`, 7 × `package-info.java`, `PolicyOverviewBffApplicationTest.java`

### [Phase 2] OpenAPI contract and code generation
> Draft by Claude: Verdict and Why drafted from the decisions recorded in this entry. Reword them in your own voice and resolve any TODO(dev) before sharing.
- **Prompt:** `prompts/02-openapi.md` (plan mode, two checkpoints: YAML review, then generation)
- **What Claude proposed:** Wrote `policies-api.yaml` (4 paths, 14 schemas, shared `BadRequest`/`NotFound`/`InternalError` problem responses with named examples), validated it with the openapi-generator CLI and a throwaway generation into the scratchpad before review. Asked two questions: optional `errors[]` on `Problem` (dev chose to add it) and how to serve the static file (dev chose a `WebMvcConfigurer`). In step B, `springdoc.api-docs.enabled=false` turned Swagger UI off too (springdoc's core config is conditional on that property); Claude stopped and offered three options instead of quietly re-enabling it. Dev chose: keep api-docs on, Swagger UI loads only the static spec, test asserts that.
- **Verdict:** ✅ Accepted
- **Why:**
  - ✅ Contract with shared problem responses and named examples, validated with the generator before I reviewed it.
  - ✅ Optional `errors[]` on `Problem`: I chose to add it. TODO(dev): reason?
  - ✅ Serving the static spec with a `WebMvcConfigurer`: my choice from Claude's options. TODO(dev): reason?
  - ✅ Swagger UI regression: Claude stopped and offered options instead of quietly re-enabling api-docs. I kept api-docs on with Swagger UI loading only the static spec, so the YAML stays the single source of truth (CLAUDE.md rule 1), and a test asserts it.
- **Outcome / files touched:** `src/main/resources/openapi/policies-api.yaml`, `pom.xml` (generator plugin), `application.yml` (springdoc), `infrastructure/config/OpenApiSpecWebConfig.java`, `OpenApiContractTest.java`

### [Phase 3] Database, migrations and seed
> Draft by Claude: Verdict and Why drafted from the decisions recorded in this entry. Reword them in your own voice and resolve any TODO(dev) before sharing.
- **Prompt:** `prompts/03-database.md`
- **What Claude proposed:** Liquibase master + formatted-SQL changesets: `001` portable schema (CHECKs for every enum, premium range, `expiry > effective`, 6 indexes + unique policy number), `002` seed generated by a deterministic single-file Java generator (`tools/seed/SeedGenerator.java`, fixed seed, byte-identical reruns, self-verifying rules, dates as `CURRENT_DATE ± n`), `004` perf data (100k rows via `generate_series` + `setseed`). Found a local Windows PostgreSQL on 5432 and asked; dev chose a configurable host port (`POSTGRES_PORT`, default 5432). Caught that an empty `LIQUIBASE_CONTEXTS` runs every changeset (perf included) and documented `none` instead. Moved the two `@SpringBootTest` tests to `*IT` on a singleton Testcontainers base (D12) since the app now needs a DB, and added `DatabaseMigrationIT` (seed rules) and `ChangelogRollbackIT` (update → rollback → update with `seed,perf` in a scratch DB). Found the JaCoCo agent was instrumenting Spring/Hibernate too (context start 38 s → 5.8 s after limiting it to project classes).
- **Verdict:** ✅ Accepted
- **Why:**
  - ✅ Formatted-SQL changesets with rollbacks and a portable schema with a CHECK per enum (D15): matches the decided stack.
  - ✅ Deterministic seed generator with relative dates (D24): reruns are byte-identical and the seed never goes stale.
  - ✅ Configurable host port (`POSTGRES_PORT`, default 5432): a local Windows PostgreSQL already held 5432, and Claude asked rather than picking a port.
  - ✅ `LIQUIBASE_CONTEXTS=none` documented instead of an empty value: an empty value runs every changeset, including the 100k perf rows.
  - ✅ `@SpringBootTest` tests moved to `*IT` on singleton containers (D12), plus migration and rollback ITs.
  - ✅ JaCoCo limited to project classes: context start went from 38 s to 5.8 s.
- **Outcome / files touched:** `docker-compose.yml`, `.env.example`, `application.yml`, `PolicyOverviewBffApplication.java` (exclusion removed), `db/changelog/**`, `tools/seed/SeedGenerator.java`, `pom.xml` (JaCoCo includes), `AbstractIntegrationTest.java`, `*IT.java`

### [Phase 4] Domain, services and persistence adapter
> Draft by Claude: Verdict and Why drafted from the decisions recorded in this entry. Reword them in your own voice and resolve any TODO(dev) before sharing.
- **Prompt:** `prompts/04-core-features.md` (plan mode: class list per package approved before coding)
- **What Claude proposed:** Framework-free domain (records/enums, `PolicyStatus.canTransitionTo`, sort whitelist as `PolicySortField`, `from > to` check in `PolicySearchCriteria`), a `PolicyRepository` port that takes "today"/"now" from the service's `Clock` so the list's expiring filter and the summary agree (D22), three services, and a JPA adapter with Specifications plus the D16 batched conditional UPDATEs via `JdbcTemplate` (fails fast on `SUCCESS_NO_INFO`). Asked two questions: time zone for "today" (dev chose UTC) and renaming the prompt's `PageRequest` to `PageQuery` to avoid clashing with Spring Data (dev agreed). Added `ddl-auto: validate` and a rolled-back `PolicyPersistenceAdapterIT` (not in the prompt) so the flag SQL, LIKE escaping and paging tie-breaker are tested now rather than in phase 6.
- **Verdict:** ✅ Accepted
- **Why:**
  - ✅ Framework-free domain, and a port that takes "today" from the service's `Clock`, so the list's expiring filter and the summary agree (D22).
  - ✅ UTC for "today": my choice. TODO(dev): reason?
  - ✅ `PageRequest` renamed to `PageQuery`: avoids confusion with Spring Data's `PageRequest`.
  - ✅ Batched conditional UPDATEs via `JdbcTemplate` (D16), failing fast on `SUCCESS_NO_INFO`.
  - ✅ `ddl-auto: validate` and `PolicyPersistenceAdapterIT`, though not in the prompt: tests with every feature (CLAUDE.md rule 7), so the flag SQL, LIKE escaping and paging were tested where they were written rather than in phase 6.
- **Outcome / files touched:** `domain/model/*`, `domain/exception/*`, `domain/port/PolicyRepository.java`, `service/*Service.java`, `infrastructure/persistence/*`, `infrastructure/config/ClockConfig.java`, `application.yml`, unit tests for status/criteria/services, `PolicyPersistenceAdapterIT`

### [Phase 5] API layer, errors and cross-cutting concerns
> Draft by Claude: Verdict and Why drafted from the decisions recorded in this entry. Reword them in your own voice and resolve any TODO(dev) before sharing.
- **Prompt:** `prompts/05-api-crosscutting.md`
- **What Claude proposed:** A thin `PolicyController` implementing the generated `PoliciesApi`, hand-written `PolicyApiMapper` plus a whitelist `PolicySortParser`, and a `GlobalExceptionHandler` extending `ResponseEntityExceptionHandler` so Spring's own errors (404 route, 405, 415) also become `ProblemDetail` with `correlationId`. Noticed the generated interface is `@Validated` (parameter errors arrive as `ConstraintViolationException`) and handled both validation paths with `errors[{field, message}]`. Kept `api` independent of `infrastructure` by reading the correlation ID from the contract's `X-Correlation-Id` response header. Correlation filter rejects unsafe incoming IDs (log injection); request log omits the query string because `q` may hold a policyholder name; actuator requests log at DEBUG. Rejected `null` IDs in a flag body (the schema doesn't). First test run caught that Spring passes a null body for its own exceptions, so 405 lacked `correlationId`; fixed.
- **Verdict:** ✅ Accepted
- **Why:**
  - ✅ Thin controller, and an exception handler extending `ResponseEntityExceptionHandler`, so Spring's own errors (404 route, 405, 415) are `ProblemDetail` too.
  - ✅ Both validation paths (`@Validated` → `ConstraintViolationException`, and body validation) return `errors[{field, message}]`.
  - ✅ Correlation ID read from the `X-Correlation-Id` response header, so `api` doesn't depend on `infrastructure`.
  - ✅ Unsafe incoming correlation IDs rejected (log injection) and the query string left out of the request log (`q` may hold a policyholder name; CLAUDE.md PII rule).
  - ✅ `null` IDs in a flag body rejected, which the schema alone doesn't do.
  - ✅ The tests caught the 405 response missing `correlationId`; fixed.
- **Outcome / files touched:** `api/PolicyController.java`, `api/GlobalExceptionHandler.java`, `api/InvalidRequestException.java`, `api/mapper/*`, `infrastructure/config/CorrelationIdFilter.java`, `RequestLoggingFilter.java`, `logback-spring.xml`, `application.yml` (health groups), `PolicyControllerTest` (@WebMvcTest), mapper/parser/filter tests, readiness IT

### [Phase 6] Test suite
> Draft by Claude: Verdict and Why drafted from the decisions recorded in this entry. Reword them in your own voice and resolve any TODO(dev) before sharing.
- **Prompt:** `prompts/06-tests.md`
- **What Claude proposed:** Reviewed existing tests first and listed gaps (no end-to-end HTTP IT, no ArchUnit, LIKE escaping and adapter edge branches only tested indirectly, PageQuery invariants untested). Dev chose: flag tests insert and delete their own policies (A1) so the shared seed is never mutated by server-side commits; PolicyApiIT keeps one HTTP case per filter while PolicyPersistenceAdapterIT keeps the edge cases (B1); a Mockito unit test for the SUCCESS_NO_INFO branch (C). All expected values in PolicyApiIT come from direct SQL, not hard-coded seed numbers. ArchUnit caught a real api ↔ api.mapper cycle (mappers threw an exception living in api); fixed by moving InvalidRequestException into api.mapper rather than loosening the rule to top-level slices. One test bug found and fixed: TestRestTemplate re-encoded `%20`.
- **Verdict:** ✅ Accepted
- **Why:**
  - ✅ Claude listed the gaps in the existing tests before writing new ones.
  - ✅ Flag tests insert and delete their own policies (A1), so server-side commits never change the shared seed.
  - ✅ One HTTP case per filter in `PolicyApiIT`, edge cases in `PolicyPersistenceAdapterIT` (B1): no duplicated coverage.
  - ✅ A Mockito unit test for the `SUCCESS_NO_INFO` branch (C), which the real database doesn't produce.
  - ✅ Expected values in `PolicyApiIT` come from direct SQL, not hard-coded seed numbers.
  - ✅ ArchUnit found a real `api` ↔ `api.mapper` cycle; fixed by moving `InvalidRequestException` rather than loosening the rule.
- **Outcome / files touched:** `api/PolicyApiIT.java`, `LayeredArchitectureTest.java`, `infrastructure/persistence/PolicySpecificationsTest.java`, `PolicyPersistenceAdapterTest.java`, `domain/model/PageQueryTest.java`, 2 new cases in `PolicyControllerTest`; `InvalidRequestException` moved `api` → `api.mapper` (imports updated)

### [Phase 7] Docker Compose and performance
> Draft by Claude: Verdict and Why drafted from the decisions recorded in this entry. Reword them in your own voice and resolve any TODO(dev) before sharing.
- **Prompt:** `prompts/07-docker-perf.md`
- **What Claude proposed:** Multi-stage Dockerfile (pinned `mvnw` in `maven:3-eclipse-temurin-25` with a BuildKit cache for `~/.m2` → `eclipse-temurin:25-jre`, non-root `app` user, read-only app jar, `MaxRAMPercentage=75`, `ExitOnOutOfMemoryError`). Found the JRE image has no curl/wget and asked how to health-check; dev chose a raw HTTP GET over bash `/dev/tcp`. Asked about Hikari sizing (proposed 20); dev chose the default 10, set explicitly via `DB_POOL_MAX_SIZE`. Compose `app` service uses interpolation with defaults (not `env_file`) and hard-wires `DB_URL` to `db:5432` so a host-oriented `.env` can't break the container. First image build failed checksum validation: the build image lacks `unzip`, so mvnw silently switched to the `.tar.gz` distribution (different SHA-256 from the pinned `.zip`); verified the zip hash matched, then installed `unzip` in the build stage only. k6 script: 10 s ramp + 60 s at 50 VUs, 60/40 list/detail, random multi-value filters, sort, pages and `q`, per-endpoint p95 thresholds. Ran it against a separate compose project (own volume, port 5434) so the dev database was not dropped: all thresholds passed (p95 74 ms overall, list 92 ms, detail 9 ms, 0 errors). Results table left for the dev.
- **Verdict:** ⚠️ Mixed: accepted most of it, overrode the pool size.
- **Why:**
  - ✅ Multi-stage image, non-root user, container-aware heap settings.
  - ✅ Health check with a raw HTTP GET over bash `/dev/tcp`, since the JRE image has no curl or wget: my choice from Claude's options. TODO(dev): reason?
  - ❌ Hikari pool size: Claude proposed 20; I kept the default 10, set explicitly with `DB_POOL_MAX_SIZE`. TODO(dev): reason? (k6 later passed at 50 VUs with 10 connections: p95 74 ms.)
  - ✅ Compose uses interpolation with defaults and hard-wires `DB_URL` to `db:5432`, so a host-oriented `.env` can't break the container.
  - ✅ Wrapper checksum failure: Claude verified the pinned hash before changing anything, then installed `unzip` in the build stage instead of loosening the check.
  - ✅ k6 run against a separate compose project, so my dev database was not dropped.
- **Outcome / files touched:** `Dockerfile`, `.dockerignore`, `docker-compose.yml`, `application.yml` (Hikari, open-in-view), `.env.example`, `perf/policies-load.js`, `docs/PERFORMANCE.md`

### [Phase 8] Caching
> Draft by Claude: Verdict and Why drafted from the decisions recorded in this entry. Reword them in your own voice and resolve any TODO(dev) before sharing.
- **Prompt:** `prompts/08-cache.md`
- **What Claude proposed:** Summary-only Caffeine cache keyed by `expiringWithinDays`, TTL `app.cache.summary-ttl` (60 s) and max size 365 (the whole key space), `recordStats` for hit/miss metrics. Asked two design questions; dev chose `@Cacheable` on the service method (next to `@Transactional`; a decorator would need an extra interface and a `@Primary` bean) and an explicit after-commit hook: domain port `PolicySummaryCacheInvalidator`, adapter registers a `TransactionSynchronization` so a rollback never evicts (rejected: transaction-aware CacheManager hides it in a flag and delays puts; domain event + listener goes beyond the port). Flagging evicts only when something was newly flagged. Cache manager accepts only the declared cache, so a typo fails loudly. Ordered the cache advice outside the transaction advice and asserted that a hit opens no transaction; a mutation check showed the default registration order also works today, so the explicit order is a guarantee rather than a fix. Integration tests clear caches before each test because they change data with plain SQL. Documented the multi-instance limitation; added the "why not cache list pages" rationale to NOTES.md.
- **Verdict:** ✅ Accepted
- **Why:**
  - ✅ Summary-only cache with max size 365 (the whole key space), so nothing useful is ever pushed out.
  - ✅ `@Cacheable` on the service rather than a decorator: a decorator would need an extra interface and a `@Primary` bean for one annotation.
  - ✅ An explicit after-commit hook behind the `PolicySummaryCacheInvalidator` port, chosen over a transaction-aware `CacheManager` (hidden behind a flag, and it delays puts) and over domain events (more than the port needs). A rollback never evicts, and phase 9 reuses the same port.
  - ✅ Evicting only when something was newly flagged.
  - ✅ Cache advice ordered outside the transaction advice: a hit opens no transaction. Claude's mutation check showed today's default order works too, so this is a guarantee rather than a fix.
  - ✅ No caching of list pages (D10).
- **Outcome / files touched:** `pom.xml` (cache starter, Caffeine), `domain/port/PolicySummaryCacheInvalidator`, `infrastructure/cache/*`, `PolicySummaryService`, `PolicyFlaggingService`, `application.yml`, `.env.example`, `docker-compose.yml`, tests (`CaffeineSummaryCacheInvalidatorTest`, `SummaryCacheIT`, flagging service test, IT base class), `docs/ARCHITECTURE.md`, `docs/DEMO.md` (section 2), `NOTES.md`

### [Phase 9] Kafka producer, idempotent consumer and DLT
> Draft by Claude: fill in Verdict and Why in your own words.
- **Prompt:** `prompts/09-kafka.md` (plan mode)
- **What Claude proposed:**
  - **Two questions, answered before coding:**
    - D26 asked for an `@Async` publisher whose rejection handler logs each lost event, but an `@Async` rejection handler only sees an opaque `Runnable`. Dev chose an explicit `PublishBatchTask` on the bounded executor, handed over by an after-commit hook, the same pattern as the phase 8 cache invalidator.
    - D20 said Kafka health is visible, but Boot 3.5 has no Kafka indicator. Dev chose a small `AdminClient` indicator, kept out of readiness.
  - **Gap found and fixed:** the flag `reason` was dropped by the controller. It now reaches the event.
  - **Consumer:** the service records the event ID first, through a JDBC INSERT that runs at once, so a racing duplicate fails before any update. A PK clash maps to a domain `DuplicateEventException`, which the listener catches outside the transaction.
  - **ArchUnit:** it caught a `domain.model` ↔ `domain.exception` cycle, so the new exception carries status names, not the enum.
  - **First full run, two real problems:**
    - Spring Kafka 3.x dead-letters to `<topic>-dlt`, not `.DLT` as D21 assumed. With auto-create off, every DLT publish failed and the partition was retried indefinitely. The destination is now set explicitly.
    - Several cached test contexts each ran a consumer in the same group, so events went to the wrong context. Now only the messaging ITs' context runs the listener.
  - **Smoke test:** in a separate compose project, the full demo flow worked: exactly 1 event, duplicate skipped, invalid transition and malformed JSON both in the DLT with `dlt-reason`, and Kafka UI online. It also showed that Git Bash rewrites `/opt/...` paths, which is now documented.
- **Verdict:** TODO(dev)
- **Why:** TODO(dev)
- **Outcome / files touched:**
  - **Build and config:** `pom.xml` (spring-kafka, awaitility, spring-kafka-test), `docker-compose.yml` (kafka, kafka-ui under `tools`), `application.yml`, `.env.example`, `db/changelog` (`003-create-processed-event.sql`)
  - **Domain:** `PolicyFlaggedEvent`, `StatusChangeOutcome`, `InvalidStatusTransitionException`, `DuplicateEventException`, ports `PolicyEventPublisher` and `ProcessedEventRepository`, two `PolicyRepository` methods
  - **Service and API:** `PolicyFlaggingService`, new `PolicyStatusChangeService`, `PolicyController` (reason)
  - **Infrastructure:** `infrastructure/persistence` (`ProcessedEventAdapter`, entity mutator, adapter), `infrastructure/messaging/*`
  - **Tests:** unit (status change, flagging events, publish task, listener), ITs (`FlaggedEventIT`, `StatusChangeConsumerIT`, `StatusChangeRaceIT`, `KafkaDownFlagIT`), the IT base class, migration ITs (changeset count)
  - **Docs:** `docs/EVENTS.md`, `docs/DEMO.md` §3–4, `docs/ARCHITECTURE.md`, `NOTES.md` (D20, D21, D26)

### [Phase 10] Finalise: docs, demo verification, audit and examiner check
> Draft by Claude: fill in Verdict and Why in your own words.
- **Prompt:** `prompts/10-finalize.md`
- **What Claude proposed:**
  - Ran `./mvnw clean verify` (144 unit + 52 integration tests green; 96.0 % instruction / 86.6 % branch coverage of hand-written code) and every demo step against a fresh compose stack. `docs/DEMO.md` now holds the real commands and output.
  - Wrote the README from the skeleton and added a "Final state vs NOTES.md" table to `docs/ARCHITECTURE.md`.
  - Audited the repo and listed the findings without fixing them. Main ones: `main` on GitHub holds only the initial commit; phase 7 k6 numbers were never recorded in `docs/PERFORMANCE.md` (NOTES says 92 ms, the journal 74 ms); `spring-kafka-test` is unused; dead-lettered events leave no app log line; the coverage report counts generated DTOs.
  - Simulated an examiner from a fresh clone and drafted 10 likely panel questions.
- **Verdict:** TODO(dev)
- **Why:** TODO(dev)
- **Outcome / files touched:** `README.md`, `docs/DEMO.md`, `docs/ARCHITECTURE.md`, `.claude/ai-journal.md`; `docs/PERFORMANCE.md` after the k6 re-run
