# CLAUDE.md — Project instructions for Claude Code

You are helping build the **Policy Overview BFF**, a Spring Boot take-home assessment for Chubb APAC.
The full brief is in `docs/REQUIREMENTS.md`; the phased plan is in `docs/IMPLEMENTATION_PLAN.md`. Read both before any task.

## Ground rules

1. **Contract first.** `src/main/resources/openapi/policies-api.yaml` is the single source of truth. Never hand-write a controller signature or DTO that the spec should generate. To change the API, change the spec first, then regenerate.
2. **Dependencies point inward.** `api → service → domain ← infrastructure`.
   - `domain` has **no** Spring, JPA, Jackson, Kafka or generated-API imports. It is plain Java (records, enums, value objects, port interfaces).
   - `service` depends on `domain` only (ports and models). It may use `@Service` and `@Transactional` and nothing infrastructure-specific.
   - `api` maps generated DTOs ⇄ domain/service types. Controllers stay thin: no business logic.
   - `infrastructure` implements domain ports (JPA, Kafka, cache). JPA entities live **only** here.
3. **Stay in scope.** Do only the current phase. Don't add features, libraries or abstractions that weren't asked for. If you think something is missing, **say so and stop**. Don't just build it.
4. **Small, reviewable steps.** After each logical unit, stop and summarise what changed so the developer can review and commit.
5. **Explain trade-offs.** When there is a real choice (library, pattern, schema), give 2–3 options with one line each and a recommendation. Don't just pick one silently.
6. **No secrets in the repo.** All config comes from environment variables with safe local defaults in `application.yml`. Use `.env.example` for documentation, and keep `.env` in `.gitignore`.
7. **Tests with every feature.** No phase is done until its tests pass with `./mvnw verify`.

## Tech stack (decided — see NOTES.md for why)

| Concern | Choice |
|---|---|
| Language / build | **Java 25**, Maven (wrapper `./mvnw`), `maven.compiler.release=25` |
| Framework | **Spring Boot 3.5.x** (latest patch) (web, validation, data-jpa, actuator). Do **not** use Boot 4 |
| API contract | OpenAPI 3.0.3 + `openapi-generator-maven-plugin` (`spring` generator, `interfaceOnly=true`, `useSpringBoot3=true`, `useTags=true`) |
| API docs UI | springdoc-openapi serving the **static** spec (not a code-derived one) |
| Database | PostgreSQL 17 (`postgres:17-alpine`, Docker). H2 is **not** used. Keep the schema and runtime SQL free of Postgres-only features (no `ILIKE`, no `jsonb`, no arrays, no `ON CONFLICT`, no `RETURNING`). Only the dev-only seed and perf changesets may be Postgres-specific |
| Migrations | **Liquibase** (`liquibase-core`): master changelog `db/changelog/db.changelog-master.yaml` that `include`s **formatted SQL** files (`--liquibase formatted sql`), one file per change, each changeset with a `--rollback` block. Seed data uses `context:seed`. Never edit an applied changeset. Add a new one instead |
| Querying | Spring Data JPA + `Specification` for dynamic filters |
| Mapping | **Hand-written mappers** (D14). No MapStruct, no Lombok |
| Errors | RFC 7807 `ProblemDetail` via a single `@RestControllerAdvice` |
| Logging | SLF4J + Logback JSON encoder, correlation ID via `X-Correlation-Id` filter + MDC |
| Health | Spring Boot Actuator (`/actuator/health`, liveness and readiness) |
| Tests | JUnit 5, Mockito, AssertJ, Spring Boot Test, **Testcontainers** (PostgreSQL, Kafka) as **singleton containers** in one abstract base class, ArchUnit for layer rules |
| Perf check | k6 script in `perf/` |
| Cache (**required**) | Caffeine via Spring Cache abstraction; actuator `caches` + `metrics` endpoints exposed for the demo |
| Messaging (**required**) | Spring Kafka, with a KRaft single-node `apache/kafka` broker in docker-compose. JSON events with a versioned envelope |

## Package layout

```
com.chubb.apac.policy
├── api/                 # controllers implementing generated interfaces, API mappers, exception handler
├── service/             # use cases: PolicyQueryService, PolicyFlaggingService, PolicySummaryService
├── domain/
│   ├── model/           # Policy, PolicyStatus, LineOfBusiness, PolicySearchCriteria, PolicySummary, PageResult
│   ├── port/            # PolicyRepository, PolicyEventPublisher (interfaces)
│   └── exception/       # PolicyNotFoundException, etc.
└── infrastructure/
    ├── persistence/     # JPA entity, Spring Data repo, Specifications, adapter implementing PolicyRepository
    ├── messaging/       # Kafka producer/consumer adapters, event schemas
    ├── cache/           # cache config
    └── config/          # web/logging/correlation-id config
```

## Resources layout

```
src/main/resources/
├── application.yml
├── openapi/policies-api.yaml
└── db/changelog/
    ├── db.changelog-master.yaml
    └── changes/
        ├── 001-create-policy-table.sql
        ├── 002-seed-policies.sql        # context: seed (dbms: postgresql, relative dates)
        ├── 003-create-processed-event.sql  # Kafka idempotency
        └── 004-perf-data.sql            # context: perf (~100k rows, dbms: postgresql)

tools/seed/                          # deterministic seed generator (writes 002)
perf/policies-load.js                # k6 load test
```

## Java 25 compatibility

- No annotation processors beyond Spring's own: no Lombok and no MapStruct (D14). Use records.
- Pin the plugin versions (openapi-generator, jacoco, surefire, failsafe). JaCoCo must be ≥ 0.8.13 to instrument Java 25 class files.
- If a plugin fails on Java 25 bytecode, report it and propose a fix. Never silently downgrade the Java version.

## Conventions

- Names: `*Controller`, `*Service`, `*Adapter`, `*Entity`, `*Mapper`. Test classes mirror production names (`PolicyQueryServiceTest`, `PolicyControllerIT`).
- Unit tests end in `Test` and run with Surefire. Integration tests end in `IT` and run with Failsafe.
- Use `BigDecimal` for money, `LocalDate` for dates, `Instant` for timestamps, and `UUID` for IDs.
- `PolicyStatus`, `LineOfBusiness`, `Region` and `Currency` are enums end to end (D15). They're stored as VARCHAR with CHECK constraints.
- `policy.version` is a technical optimistic-locking column (D16). It's never exposed in the API.
- **NOTES.md is binding.** Decisions D1–D26 and assumptions A1–A13 override anything else. If a task conflicts with them, stop and ask.
- Page `size` defaults to 20 and is capped at 100. Sort is whitelisted to known fields. Reject unknown fields with a 400.
- Every error response is a `ProblemDetail` with `type`, `title`, `status`, `detail`, `instance` and `correlationId`.
- Never log full request bodies or PII beyond policy IDs.

## Git (personal GitHub repository)

The remote `origin` is the developer's personal GitHub repo, branch `main`. Never change the remote, force-push, rebase or rewrite pushed history.
At the end of each phase, once tests pass **and the developer has approved the changes**, stage, commit and then `git push origin main`. Commit with a Conventional Commit that describes **intent**, e.g. `feat(api): add list endpoint with filtering and pagination`. Use the sequence in `docs/IMPLEMENTATION_PLAN.md` as a guide. Never use "update" or "fix stuff". Never commit `.env`, `target/` or `.idea/`. Before every push, run `git status` and check that no secrets are staged.

## AI journal duty

At the end of each phase, append a **draft** entry to `.claude/ai-journal.md` using the template in that file. Fill in *Prompt*, *What Claude proposed* and *Files touched*. Leave *Verdict* and *Why* as `TODO(dev)`: the developer must write those in their own words.

## Commands

```bash
./mvnw clean verify               # build + unit + integration tests (Windows: mvnw.cmd)
docker compose up --build         # full stack: db, kafka, app
./mvnw spring-boot:run -Dspring-boot.run.profiles=local
k6 run perf/policies-load.js      # p95 check
```
