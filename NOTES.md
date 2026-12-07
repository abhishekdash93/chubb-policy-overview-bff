# NOTES — Decisions & Assumptions

> Written **before** coding (phase 0) and kept current. Examiners read it to see the thinking.
> Each decision has: **what**, **why**, and **the alternative rejected**.
> Scope note: time is **not** a planning constraint for this submission. Scope is driven by quality, not by a clock.

## Decisions

| # | Decision | Why | Alternative considered |
|---|---|---|---|
| D1 | Java 25 (LTS) + Spring Boot 3.5.x | Commercial Insurance stack; latest LTS; Boot 3.5 supports Java 17–25 and is the mature 3.x line, so the plugin ecosystem is stable | Spring Boot 4.x (newer, but a major upgrade with more plugin-compatibility risk); .NET (equally valid; less familiar to me) |
| D2 | **PostgreSQL 17** in Docker (`postgres:17-alpine`) | Explicitly allowed by the brief for local development. Light image (~100 MB vs ~1.5 GB), starts in a few seconds (fast Testcontainers ITs), native `UUID`/`BOOLEAN` types, runs natively on Apple Silicon. The schema uses only common types and no Postgres-only features, but formatted SQL is written for one database: moving to Azure SQL means rewriting each changeset (types, booleans, the seed's date arithmetic). Mechanical, but a rewrite, not a switch | SQL Server 2022 (the brief's preference, matching CDP production on Azure SQL; heavier image and slow cold start). |
| D2b | Liquibase with **formatted SQL** changesets | Plain, reviewable SQL, plus Liquibase's explicit rollbacks, `contexts` (seed data only in non-prod) and checksums/locking | Flyway (simpler, but rollback is paid and there are no contexts); YAML/XML changelogs (DB-agnostic, but harder to review) |
| D3 | `openapi-generator` → interfaces only; controllers implement them | Spec stays the source of truth; compile error if code drifts from the contract | Code-first springdoc annotations (contract becomes a by-product) |
| D4 | Domain is framework-free; JPA entity separate from domain model | "Infra must not leak into domain/service"; testable without Spring | Annotate the domain with JPA (less code, but leaks persistence) |
| D5 | Dynamic filtering with JPA `Specification` | Composable, type-safe, avoids N query methods | QueryDSL (extra codegen); native SQL (less maintainable) |
| D6 | Summary aggregated with SQL `GROUP BY` | Scales with data; meets p95 | Load all rows and aggregate in Java (O(n) memory) |
| D7 | Errors as RFC 7807 `ProblemDetail` | Standard, built into Spring 6, front-end friendly | Custom error envelope |
| D8 | Offset pagination (`page`,`size`), size capped at 100 | Matches the brief; the dashboard needs page numbers | Keyset/cursor (better at deep pages; future work) |
| D9 | Sort format `field,direction`: **exactly one key, direction required** (`sort=premiumAmount` or two keys → 400), whitelisted fields, **default `effectiveDate,desc`**, with **`id` always appended as a tie-breaker** | Spring convention; the whitelist prevents arbitrary column sorts; newest first is the natural dashboard view. `effectiveDate` isn't unique, so without a tie-breaker offset pages can repeat or skip rows | `field.desc` as on the slide |
| D10 | Caffeine local cache for **summary only**, evicted on write (after commit) + 60 s TTL. Summary includes `flaggedCount` so eviction after a flag produces a visible change | Zero infra; easy to reason about. List pages have high key cardinality and are already fast, so caching them adds staleness for little gain | Redis (needed for multi-instance consistency: future); caching list pages |
| D11 | Kafka events published **after commit**; idempotent consumer via a `processed_event` table | No phantom events on rollback; duplicates are harmless. **Known gap:** if the broker is down after the commit, the event is **lost**; the failure is logged at ERROR with `eventId`, `policyId` and `correlationId` so it can be traced and replayed by hand. The transactional outbox is the production fix | Outbox pattern now (more moving parts); publishing inside the transaction (phantom events) |
| D12 | Testcontainers for ITs, as **singleton containers** (one PostgreSQL + one Kafka per test JVM, shared by an abstract base class) | Real PostgreSQL/Kafka, same Liquibase changelog as runtime; containers start once per JVM instead of once per class | H2 (dialect differences hide bugs); one container per test class (slow) |
| D13 | Caching **and** Kafka implemented as **required** scope, with a live demo | They exercise the hardest BFF concerns (stale data, invalidation, at-least-once delivery, idempotency) | Skip them, as the brief allows |
| D14 | **Hand-written mappers** (no MapStruct) | Few types; no annotation-processor risk on Java 25; mappings are explicit and easy to review | MapStruct (less boilerplate, but one more processor to keep compatible) |
| D15 | `Region` and `Currency` are **enums** in the spec and the domain; stored as `VARCHAR` with `CHECK` constraints | Brief types them as String, but they're closed sets: enums give free validation in the API (400 on bad values), typed filters and Swagger dropdowns. The column stays a string, so adding a value is a migration + enum change | Free-text strings (no validation; typos become empty results) |
| D16 | **Optimistic locking**: technical `version` column on `policy` (beyond the 14 business fields). Flagging runs **one conditional UPDATE per ID, sent as a single JDBC batch** (≤ 100): `UPDATE policy SET flagged_for_review = TRUE, version = version + 1, updated_at = ? WHERE id = ? AND flagged_for_review = FALSE`. Each statement's update count (1 or 0) says exactly which IDs were newly flagged. pgjdbc always returns real counts; if a driver ever returns `SUCCESS_NO_INFO` (-2), the adapter fails fast rather than guess. The consumer updates via the entity with `@Version` | Each UPDATE is atomic: under concurrency the row lock makes the second writer see `TRUE` and update 0 rows, so an ID is never reported as newly flagged twice. No `RETURNING`. In the consumer, an `OptimisticLockException` is retried by the Kafka error handler | One bulk UPDATE (returns only a total count, not *which* IDs); `UPDATE … RETURNING` (Postgres-only); select-then-update (race between the two statements); pessimistic locks (contention) |
| D17 | Status-change consumer rules: an **explicit transition table**, ordering by **partition key** | See A9. Keying events by `policyId` gives per-policy ordering, so there's no extra "last status change" column. Terminal states protect against regressions | Timestamp comparison against `updatedAt` (wrong: `updatedAt` also moves on flag, so valid events would be rejected as stale) |
| D18 | List filters accept **multiple values** (`?status=ACTIVE&status=PENDING`), likewise `lineOfBusiness` and `region` | Dashboard filters are multi-select; repeated query params are the OpenAPI default (`explode: true`) | Single value per filter (forces N calls from the front end) |
| D19 | `PolicySummary` includes a `flaggedCount` field (count of policies with `flaggedForReview = true`) | Without it, evicting the summary cache after a flag operation produces no visible change — the recomputed summary would be identical, making cache invalidation pointless | Omit it (simpler schema, but cache demo becomes meaningless) |
| D20 | Kafka is **not** in the readiness health group; the database is | Reads and the summary don't need Kafka, so a broker outage shouldn't take the API out of the load balancer. Publish failures are logged (D11) and the consumer catches up when the broker returns. Kafka health is still visible under `/actuator/health` (component `kafka`, a small custom indicator: Boot 3.5 has none; phase 9 decision) | Kafka in readiness (one broker outage takes the whole API down) |
| D21 | Topics are created by the app as `NewTopic` beans, 3 partitions each (the DLT too, because the dead-letter recoverer writes to the same partition number). Broker auto-create is **disabled**. DLT name = source topic + `.DLT`, set **explicitly** on the recoverer (phase 9: Spring Kafka 3.x defaults to `-dlt`, which would not exist with auto-create off) | Topics are declared in code and reviewed with it; auto-create hides typos by silently creating the wrong topic | Broker auto-create; a separate init container |
| D22 | The list endpoint also accepts `flagged` (boolean) and `expiringWithinDays` (1–365; same meaning as A1: ACTIVE and expiring between today and today + N) | The dashboard's "flagged" and "expiring soon" tiles need a list to click through to; without these filters the numbers are dead ends | Front end re-filters client-side (impossible with paging) |
| D23 | Flag body is an object `{policyIds, reason?}`, not the brief's bare array of IDs | An object can grow (`reason` today, more later) without a breaking change; a bare JSON array can't | Bare array (matches the brief literally, but frozen) |
| D24 | Seed dates are **relative to the day the database is created** (`CURRENT_DATE + n`); the generator writes offsets, not fixed dates. The seed changeset is marked `dbms:postgresql` | Fixed dates rot: weeks after cloning, "expiring soon" would be 0 and ACTIVE policies would be past expiry. Seed data is dev-only, so being Postgres-specific there doesn't affect the portable schema | Fixed dates (rot); a Java seeder (moves seed out of Liquibase) |
| D25 | A separate `perf` Liquibase context adds ~100k generated rows (`generate_series`, Postgres-only, never on by default). k6 runs with `LIQUIBASE_CONTEXTS=seed,perf` | p95 on 240 rows proves nothing; 100k rows exercises the indexes, the count query and the `LIKE` scan | Measuring on the seed only |
| D26 | Publishing never runs on the HTTP request thread. An after-commit hook hands one explicit `PublishBatchTask` per flag request to a small **bounded** executor (`kafkaPublisher`: 2 threads, queue 500); the rejection handler logs **each** event of a rejected task at ERROR as lost. Phase 9 decision: an explicit task instead of `@Async`, because an `@Async` rejection handler only sees an opaque `Runnable` and could not log the lost events' IDs (D11). Producer timeouts are short (`max.block.ms=2000`, `request.timeout.ms=5000`, `delivery.timeout.ms=10000`). Within one flag batch, **after the first failed send the rest are not attempted**: each is logged at ERROR as lost (D11) | The flag response returns as soon as the DB commits, whatever Kafka is doing. `max.block.ms` applies per send, so without these rules 100 IDs with the broker down would block for ~200 s (in the request, or tying up the publisher thread). Stopping after the first failure bounds the worst case to ~2 s per batch | Short timeouts alone (still ~200 s for 100 IDs); sending in the request thread; an unbounded executor (memory risk during a long outage) |

## Assumptions

- **A1** "Expiring soon" = `status = ACTIVE` and `expiryDate` within the next `expiringWithinDays` days. Default **30**, bounded **1–365** (anything else is a 400).
- **A2** Flagging is **idempotent** and partial-success: HTTP 200 with three lists: `flaggedIds` (newly flagged), `alreadyFlaggedIds` (already flagged, no change) and `notFoundIds`. **Events are published only for `flaggedIds`**, so downstream never sees no-op changes. 1–100 IDs per request (typed as a `List`; **duplicates → 400**, validated in the service layer). Optional `reason` (max 500 chars), carried into the event. Duplicates are **rejected, not silently removed**: idempotency means repeating the *request* is safe, but a duplicate *inside* one request is almost always a front-end selection bug, and a 400 surfaces it early.
- **A3** An all-unknown request still returns 200 (with everything in `notFoundIds`). A 404 is reserved for single-resource GETs.
- **A4** Premium totals by LoB are grouped **per currency** (no FX conversion. A real BFF would get rates from a downstream service).
- **A5** Free-text `q`: case-insensitive "contains" across policyNumber, policyholderName and underwriter, **2–100 chars**. Implemented with `lower(column) LIKE lower(:q)` through the JPA Criteria API (portable; no Postgres-only `ILIKE`). `%` and `_` in the input are escaped.
- **A6** 8 APAC regions: SINGAPORE, HONG_KONG, AUSTRALIA, JAPAN, THAILAND, MALAYSIA, INDONESIA, PHILIPPINES. Currency is one of the brief's six (USD, SGD, HKD, AUD, JPY, THB). The seed uses the local currency where it exists (SG→SGD, HK→HKD, AU→AUD, JP→JPY, TH→THB); **MY, ID and PH use USD**, since their local currencies aren't in the brief's list. ~10% of the other regions' policies are also in USD (common for Marine and cross-border cover).
- **A7** No authentication; it would sit at the API gateway (future work).
- **A8** `effectiveDateFrom` / `effectiveDateTo` are inclusive; `from > to` → 400.
- **A9** Status-change consumer:
  - Allowed transitions: `PENDING → ACTIVE | CANCELLED`, `ACTIVE → EXPIRED | CANCELLED`. `EXPIRED` and `CANCELLED` are terminal.
  - Same status as current → treated as a no-op success (recorded as processed, no update).
  - Idempotency, two layers: (1) **fast path**: if `processed_event` already has the `eventId`, skip and log (no exception, covers ordinary redelivery); (2) **race guard**: otherwise, in one transaction, insert the `processed_event` row *first*, then apply the change. If two consumers race (e.g. during a rebalance), the second hits a primary-key violation. In Postgres that aborts the transaction, so nothing is skipped *inside* it: the whole transaction rolls back (correct, because the other consumer applied the change), and the listener, **outside** the transaction, catches `DataIntegrityViolationException` on that key, logs `duplicate event skipped` and acknowledges. Never retried, never sent to the DLT.
  - Invalid transition or unknown policy → **not retried**; sent to the DLT with the reason in a header.
  - Malformed payload → DLT (non-retryable).
  - Transient errors (DB down, optimistic-lock conflict) → retried 3× with backoff, then the DLT.
  - On success: update status, bump `updatedAt` and `version`, record `eventId` in `processed_event` (same transaction), **evict the summary cache after commit**.
- **A10** The summary is **global** (no region or line-of-business filters). It feeds the dashboard's headline tiles; filtered breakdowns come from the list endpoint. The cache key stays `expiringWithinDays` only. Filtered summaries are future work (the cache key would then include the filters).
- **A11** `flaggedForReview` is independent of status: a status change (including to CANCELLED or EXPIRED) leaves the flag unchanged, because a cancelled policy can still need a review.
- **A12** There is no unflag endpoint (the brief only asks for flagging), so `flaggedCount` only grows.
- **A13** The BFF does **not** auto-expire policies. Status is owned upstream and arrives via `policy.status-changed.v1`; a scheduler here would compete with that source of truth. "Expiring soon" always checks `expiry_date >= today`, so it stays correct either way. The schema enforces `expiry_date > effective_date`.

## Deliberately not built (and why)

- Authentication / authorisation: a gateway concern; out of scope for a BFF take-home.
- Transactional outbox: after-commit publish is acceptable for this scope. The loss window is documented in D11 and `docs/EVENTS.md`.
- Distributed cache: single instance in scope; Redis is the path for multiple instances.
- Caching list pages (D10): the key would be every combination of filters, page, size and sort, so the hit rate is low and memory grows with the variety of queries. Every flag or status change would also have to evict all of them (a flag changes which policies match `flagged=true`). Lists are already fast without a cache (p95 106 ms on 100k rows, `docs/PERFORMANCE.md`), so caching them would add staleness for little gain.
- Keyset pagination: not needed at this data size; documented as a scale path.
- Unflagging: not in the brief. It would be `PATCH /policies/unflag` with the same three-list response and a `PolicyUnflagged` event.
- `processed_event` cleanup: rows would be kept 30 days (longer than any Kafka retention/replay window) and removed by a scheduled job. Not built; the table is tiny at this scale.
- Out-of-order protection beyond per-key ordering (event version numbers per policy): would need an upstream sequence number.

## Phase 0 review — what Claude proposed and what I decided

| Claude's point | Decision |
|---|---|
| Pick a time budget; cut Kafka UI, DLT, shorten k6, merge phases 5+6 | **Rejected.** Time isn't a constraint here; full scope stays, including the DLT and Kafka UI for the demo |
| Currency for MY/ID/PH | **Accepted** → USD (A6) |
| Consumer rules undefined | **Accepted, decided my way** → transition table + DLT rules (A9). **Rejected** the comparison against `updatedAt` (D17) |
| No optimistic locking | **Accepted, extended** → `version` column + conditional UPDATEs (D16) |
| Mapping choice | **Accepted** → hand-written (D14) |
| `alreadyFlaggedIds`; events only for newly flagged | **Accepted** (A2) |
| Bound `days` to 1–365 | **Accepted** (A1) |
| State the after-commit loss risk explicitly | **Accepted** (D11) |
| Singleton containers | **Accepted** (D12) |
| Region as enum | **Accepted**, and also applied to Currency (D15) |
| Codegen spike on Java 25 in phase 1 | **Accepted** → phase 1 verifies the toolchain first |
| Multi-value filters, default sort, `q` max 100 | **Accepted** (D18, D9, A5) |
| Kafka events documented outside OpenAPI | **Accepted** → `docs/EVENTS.md` |
| Dropped `reason` from the flag request | **Overrode** → kept as optional; it's useful context in the event (A2) |
| A flag doesn't change anything the summary shows, so evicting on flag is pointless | **Accepted** → `flaggedCount` in the summary (D19) |
| 404 listed on every operation | **Accepted** → 404 only on GET by ID (A3) |
| `uniqueItems` makes the generator use a `Set`, so duplicates vanish instead of giving a 400 | **Accepted** → `List` + service-layer check (A2) |
| Phase 1 health check needs a database that doesn't exist yet | **Accepted** → datasource auto-config excluded until phase 3 |
| One bulk UPDATE can't say *which* IDs were flagged | **Accepted** → batched per-ID conditional UPDATEs (D16) |
| Sort is not stable across pages | **Accepted** → `id` tie-breaker (D9) |
| Lost events leave no trace | **Accepted** → ERROR log (D11) |
| Summary filters, flag vs status change, unflag, Kafka in readiness, topic creation | **Decided** → A10, A11, A12, D20, D21 |
| k6 runs before cache and Kafka exist | **Accepted** → re-run in phase 10 |
| Awaitility for Kafka ITs | **Accepted** (test scope, version from the Boot BOM) |
| `LIKE '%q%'` is a full scan | **Accepted** → stated in PERFORMANCE.md, trigram index as the scale path |
| Seed dates go stale after cloning | **Accepted** → relative dates, Postgres-only seed changeset (D24) |
| Nothing expires a policy when its date passes | **Decided** → not the BFF's job; status is owned upstream (A13) |
| "Expiring soon" / flagged tiles can't be clicked through | **Accepted** → `expiringWithinDays` and `flagged` list filters (D22) |
| Flag body differs from the brief | **Accepted** → recorded as deliberate (D23) |
| Sort rules not stated | **Accepted** → one key, direction required (D9) |
| Two consumers inserting the same `processed_event` | **Accepted** → insert-first, PK violation = duplicate (A9); retention documented |
| p95 on 240 rows proves little | **Accepted** → `perf` context with ~100k rows (D25) |
| D2 "dialect swap" overstated | **Accepted** → reworded |
| D16 "portable" overstated (`SUCCESS_NO_INFO`) | **Accepted** → fail fast on -2 |
| Silently de-duplicate IDs instead of 400 | **Rejected** → a duplicate in one request signals a client bug; idempotency is about repeating requests (A2) |
| Kafka outage blocks HTTP flag requests | **Accepted** → short producer timeouts + async callback + IT with no broker (D26) |
| Re-check: per-send timeouts still add up (100 IDs ≈ 200 s) | **Accepted** → `@Async` bounded publisher + stop after the first failed send in a batch (D26) |
| Re-check: a PK violation aborts the Postgres transaction, so it can't be skipped inside it | **Accepted** → existence check as fast path; on a race the transaction rolls back and the listener treats the PK violation as a duplicate (A9) |
| Testcontainers on Docker Engine 29, Mockito agent on Java 25 | **Accepted** → added to the phase 1 spike |

## Shortcuts taken

- _Fill in as you go._

## With more time I would

- _Fill in at the end._
