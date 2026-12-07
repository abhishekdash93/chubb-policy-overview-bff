# AI Working Journal

> How I directed Claude Code on this build: what it proposed, where I pushed back, and what it caught that I missed. Full prompts are in [`prompts/`](../prompts/).
>
> ✅ accepted · ⚠️ challenged · ❌ overrode
>
> _Drafted by Claude from the session history and commits, including the reasons, for me to review and reword._

## Highlights

The moments that changed the design, not just the code:

| # | What happened | Who caught it | What changed |
|---|---|---|---|
| 1 | Claude proposed cutting the Kafka UI and DLT to save time | ❌ Me | Kept both: they are how I demonstrate reliability |
| 2 | Claude suggested dropping stale events by comparing `updatedAt` | ⚠️ Me | Flagging also changes `updatedAt`, so valid events would be dropped. Used per-key ordering + a transition table instead (D17, A9) |
| 3 | My bulk `UPDATE` for flagging returned only a total count | Claude | Switched to one conditional `UPDATE` per ID in a batch, so we know exactly which IDs were newly flagged (D16) |
| 4 | First Kafka run: every dead letter failed to publish | Claude | Spring Kafka 3.x writes to `<topic>-dlt`, not `.DLT`. Set the destination explicitly |
| 5 | Claude proposed a DB pool of 20 | ❌ Me | Kept 10. The k6 run later used at most 4 of them with 50 users |
| 6 | An applied Liquibase changeset had lost its table name | Me | Restored it from git before it was committed |
| 7 | A dead-lettered event left no trace in the app logs | Me, while testing in Kafka UI | Added WARN logs for retries and dead letters, and INFO logs for every consumed event |

## Phase by phase

| Phase           | Built                                            | The key call                                                 | Verdict |
|-----------------|--------------------------------------------------|--------------------------------------------------------------|---------|
| 0 Plan          | Decisions D1–D26, assumptions A1–A13             | Kept the DLT, Kafka UI and `reason`; a duplicate ID is a 400 | ⚠️ ❌   |
| 1 Scaffold      | Java 25 spike, Spring Boot 3.5 skeleton          | Prove the risky toolchain on throwaway code first            | ✅      |
| 2 OpenAPI       | Contract and generated interfaces                | Swagger UI loads only the static YAML                        | ✅      |
| 3 Database      | Liquibase, deterministic seed, 100k perf rows    | `none` instead of an empty context (which runs everything)   | ✅      |
| 4 Core          | Domain, services, JPA adapter                    | One UTC `Clock` for "today"                                  | ✅      |
| 5 API           | Controller, ProblemDetail errors, correlation ID | Query string kept out of logs (PII)                          | ✅      |
| 6 Tests         | End-to-end ITs, ArchUnit                         | Fixed a package cycle instead of loosening the rule          | ✅      |
| 7 Docker + perf | Image, compose, k6 script                        | Pool of 10, not 20                                           | ❌      |
| 8 Cache         | Caffeine summary cache                           | Evict only after commit, behind a domain port                | ✅      |
| 9 Kafka         | Publisher, idempotent consumer, DLT              | Explicit publish task instead of `@Async`                    | ✅      |
| 10 Finalise     | README, demo script, audit                       | Audit listed gaps without fixing them                        | ✅      |
| After 10        | Docs trim, consumer logging, perf results        | See below                                                    | ❌      |

---

## Entries

### Phase 0 · Plan review ⚠️ ❌
**Asked:** `00-plan.md`, then `00a-apply-decisions.md`
**Claude:** reviewed the plan three times. Raised gaps (currency per region, consumer rules, no optimistic locking), proposed `alreadyFlaggedIds`, singleton containers, a Region enum, a codegen spike, multi-value filters. Also proposed cutting scope and dropping `reason`.
**My call:** accepted 39 points, challenged 2, overrode 2.
- ❌ Scope cuts: time isn't the constraint; the DLT and Kafka UI show reliability.
- ❌ Dropping `reason`: kept it optional, it's useful context in the event.
- ⚠️ Stale-event check on `updatedAt`: wrong signal (see Highlight 2).
- ⚠️ Silently de-duplicating flag IDs: kept the 400. Idempotency is about repeating a request; a duplicate inside one request is a front-end bug worth surfacing (A2).
- ✅ The re-checks caught flaws in my own fixes: a bulk UPDATE can't say which IDs changed (D16), per-send timeouts could add up to ~200 s for 100 IDs (D26), and a PK violation aborts a Postgres transaction, so a duplicate must be handled outside it (A9).

**Files:** `NOTES.md`, `CLAUDE.md`, `docs/IMPLEMENTATION_PLAN.md`, `docs/EVENTS.md`, `prompts/01–10`

### Phase 1 · Java 25 spike and scaffold ✅
**Claude:** proved openapi-generator, JaCoCo, Testcontainers, the Mockito agent and ArchUnit on Java 25 with throwaway code, then scaffolded on Boot 3.5.16 with pinned plugins and a SHA-256-pinned Maven wrapper.
**Why:** the riskiest part was proven before anything depended on it, and a fresh clone builds the same way.
**Files:** `pom.xml`, `mvnw*`, `application.yml`, `package-info.java` ×7, smoke test

### Phase 2 · OpenAPI contract ✅
**Claude:** wrote `policies-api.yaml` (4 paths, 14 schemas, shared error responses) and validated it with the generator before review. When disabling `/v3/api-docs` also killed Swagger UI, it stopped and offered three options instead of quietly re-enabling it.
**My call:**
- Optional `errors[{field, message}]` on `Problem`: a front-end form needs to know *which* field failed so it can highlight it, instead of parsing the `detail` text. It's optional, so every other error stays plain RFC 7807 and clients that ignore it don't break.
- Serve the spec with a `WebMvcConfigurer`: it serves the exact file the interfaces are generated from (`classpath:/openapi/`), with no copy. The alternatives were a second copy in `static/` that could drift, or a hand-written controller just to return a file.
- Keep api-docs on but load only the static YAML, with a test, so the YAML stays the single source of truth.
**Files:** `policies-api.yaml`, `pom.xml`, `OpenApiSpecWebConfig.java`, `OpenApiContractTest.java`

### Phase 3 · Database and migrations ✅
**Claude:** formatted-SQL changesets with rollbacks, a deterministic seed generator with relative dates (never goes stale), and 100k perf rows. It asked before choosing a port when a local PostgreSQL held 5432, and spotted that an empty `LIQUIBASE_CONTEXTS` runs every changeset, perf data included.
**Bonus:** limiting JaCoCo to project classes cut test context start from 38 s to 5.8 s.
**Files:** `db/changelog/**`, `tools/seed/SeedGenerator.java`, `docker-compose.yml`, migration and rollback ITs

### Phase 4 · Domain, services, persistence ✅
**Claude:** framework-free domain, a repository port that takes "today" from the service's `Clock` (so the list filter and the summary agree), batched conditional UPDATEs, and an adapter IT that wasn't in the prompt.
**My call:**
- UTC for "today": the portfolio spans APAC time zones from Thailand (UTC+7) to Australia (up to UTC+11), so there is no single "local" business day. The server's own zone would be worse: my laptop and the Docker container could disagree on the date. One fixed zone keeps the list filter, the summary and the tests consistent. Trade-off: around midnight UTC the date can be a day off for a user, which is acceptable for an "expiring within N days" tile; per-region zones would be the refinement.
- Renamed `PageRequest` to `PageQuery` to avoid clashing with Spring Data.
**Files:** `domain/**`, `service/*`, `infrastructure/persistence/*`, `ClockConfig.java`

### Phase 5 · API layer and cross-cutting ✅
**Claude:** thin controller on the generated interface; one exception handler that also turns Spring's own 404/405/415 into `ProblemDetail`; both validation paths return `errors[{field, message}]`; unsafe correlation IDs rejected (log injection); query string left out of logs because `q` may hold a name.
**Caught by tests:** the 405 response was missing `correlationId`. Fixed.
**Files:** `api/**`, `CorrelationIdFilter.java`, `RequestLoggingFilter.java`, `logback-spring.xml`

### Phase 6 · Test suite ✅
**Claude:** listed the gaps before writing tests. Flag tests create and delete their own policies; expected values come from SQL, not hard-coded numbers.
**Caught by ArchUnit:** a real `api` ↔ `api.mapper` cycle. Fixed by moving one exception, not by weakening the rule.
**Files:** `PolicyApiIT.java`, `LayeredArchitectureTest.java`, specification, adapter and `PageQuery` tests

### Phase 7 · Docker and performance ❌
**Claude:** multi-stage image (non-root, container-aware heap), compose with safe defaults, and the k6 script. When the wrapper checksum failed, it verified the pinned hash before changing anything, then installed `unzip` rather than loosening the check.
**My call:**
- ❌ Hikari pool: Claude proposed 20, I kept 10. A bigger pool isn't faster. With `open-in-view=false` a request holds a connection only for its service call, a few milliseconds, so 10 connections serve far more than 10 users. Every extra connection also costs PostgreSQL memory and is multiplied by the number of app instances. I wanted to measure before growing it: the 2026-12-07 k6 run used at most 4 connections at 50 users.
- ✅ Health check as a raw HTTP GET over bash `/dev/tcp`: the JRE image has no curl or wget, and this adds nothing to install, patch or scan. A Java-based check would start a JVM every 10 s. It also checks the readiness group (app + database), not just that the port is open.

**Files:** `Dockerfile`, `docker-compose.yml`, `perf/policies-load.js`, `docs/PERFORMANCE.md`

### Phase 8 · Caching ✅
**Claude:** summary-only Caffeine cache (max 365 = the whole key space), `@Cacheable` on the service, and eviction after commit through a `PolicySummaryCacheInvalidator` port, so a rollback never evicts. Cache advice runs outside the transaction, so a hit needs no DB connection.
**Why not the alternatives:** a transaction-aware `CacheManager` hides the behaviour behind a flag; domain events were more than the port needs. Phase 9 reused the same pattern.
**Files:** `infrastructure/cache/*`, `PolicySummaryService`, `PolicyFlaggingService`, `SummaryCacheIT`

### Phase 9 · Kafka ✅
**Claude:** asked two questions before coding. I chose an explicit `PublishBatchTask` on a bounded executor (an `@Async` rejection handler can't see which events were lost) and a small `AdminClient` health check kept out of readiness.
**Caught along the way:** the flag `reason` never reached the event; the `-dlt` naming bug (Highlight 4); several test contexts stealing each other's events from one consumer group; an ArchUnit cycle in the domain.
**Why I accepted it:**
- The explicit task means a lost event is logged at ERROR with its IDs. Without an outbox, that traceability is the whole point of D11; with `@Async` I couldn't say which events were lost.
- Keeping Kafka out of readiness means a broker outage degrades events, not the API: the dashboard keeps working.
- The bugs were caught by our own integration tests before any demo, and each fix was the narrow one (name the DLT explicitly, run the listener in one test context) rather than a workaround.

**Files:** `infrastructure/messaging/*`, `PolicyStatusChangeService`, `003-create-processed-event.sql`, messaging ITs, `docs/EVENTS.md`

### Phase 10 · Finalise ✅
**Claude:** ran the full build (196 tests green, 96 % instruction coverage of hand-written code), replayed every demo step, wrote the README, audited the repo and listed findings without fixing them, and drafted 10 likely panel questions.
**Why I accepted it:**
- Listing the audit findings without fixing them kept the last phase a review, not a new round of changes. I decided what to fix and when: the missing DLT logs and the missing perf numbers were both fixed later (see below).
- Replaying every demo step on a fresh stack means `DEMO.md` shows real output, not what we expected the output to be.

**Files:** `README.md`, `docs/DEMO.md`, `docs/ARCHITECTURE.md`

---

## After phase 10

### Bruno collection and onboarding HLD ✅
**Built:** 60 Bruno requests with tests (`49b1fd9`) and an onboarding high-level design (`b360f11`).
**Why:**
- Bruno stores requests as plain-text `.bru` files in the repo, so reviewers can run every endpoint and its assertions without a Postman account or cloud sync, and the collection is versioned with the code.
- The HLD gives a new developer one entry point, from the big picture down to where each piece lives in the code. It was later trimmed so it doesn't repeat ARCHITECTURE.md.

### Docs trimmed for reviewers ✅
**Asked:** "simplify the 4 API data-flow diagrams and cut the fluff; list the plan before editing."
**Claude:** listed what it would cut first. I chose where the diagrams go (ARCHITECTURE.md) and what counts as the 4 flows (the HTTP endpoints). The sequence diagrams became 5–7-node flowcharts; HLD.md went from 527 to 310 lines. ARCHITECTURE.md grew instead of shrinking (about 100 lines planned, 172 delivered) because the diagrams were added; Claude said so rather than hiding it.
**Why:** reviewers have a few minutes per document. A 35-step sequence diagram can't be explained in that time; a 6-node flowchart can. The detail didn't disappear: edge cases and decision IDs stay as short bullets under each diagram, and NOTES.md still holds the full reasoning.
**Commit:** `37b0384`

### The changeset that lost its table name ⚠️
**What happened:** reviewing the diff, I spotted `INSERT INTO   (id, …` in `002-seed-policies.sql` and asked Claude why it had removed the table name.
**Claude:** showed from the file's modification time that the change wasn't from its own edits, and restored the file with `git checkout`.
**Why it mattered:** an applied changeset must never change; Liquibase would have failed its checksum on any database where it had already run.

### Consumer logging ✅
**What happened:** I tested the status-change consumer from Kafka UI. Both attempts landed in the DLT: the first because the UI editor dropped the outer `{ }`, the second because I produced straight to the `.DLT` topic. The app logged nothing either time, a gap the phase 10 audit had already listed.
**Asked:** "add the WARN log when an event is dead-lettered, and proper logs when messages are consumed."
**Claude:** a `RetryListener` that logs each failed attempt (WARN), each dead letter (WARN, with the same reason as the `dlt-reason` header) and a failed DLT publish (ERROR), plus an INFO "received" line and `durationMs` for every consumed event. Never the payload. Checked in unit tests and against a real broker.
**Commit:** `fc64aa2`

### Producer idempotency: checked, not changed
**Asked:** "are we maintaining producer idempotency for the flagged topic?"
**Claude:** yes, but only because Kafka 3.x turns it on by default; the app logs show `enable.idempotence = true` and an assigned `producerId`. It recommended setting it explicitly, so a later config change like `acks: 1` fails at startup instead of silently turning it off. **Not applied yet** (see "Still open").

### Performance results recorded ✅
**What happened:** the phase 10 audit had found the k6 numbers were never written down. I asked Claude to run the test and fill in `docs/PERFORMANCE.md`.
**Result** on 100,240 rows with cache and Kafka running: list p95 **104 ms**, detail p95 **16 ms**, 0 errors, all thresholds pass. The perf stack ran under its own compose project so the demo data was untouched.
**Commit:** `6bc487f`

---

<!--
New entry template:

### Phase N · Short title ✅/⚠️/❌
**Asked:** `prompts/NN-xxx.md` or a one-line summary
**Claude:** 1–3 lines
**My call / Why:** in my own words
**Files / commit:** …
-->
