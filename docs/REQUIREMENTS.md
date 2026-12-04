# Requirements — Policy Management BFF Service

> Source: *Chubb APAC Backend Take-Home Assessment Explainer* and *How to Structure a Take-Home Assessment Repository* videos.
> This file is the single place to look up what is asked. Anything not stated here is an **assumption** and belongs in `NOTES.md`.

---

## 1. The brief

- Chubb's APAC operations team manages insurance policies across multiple regions.
- The front-end team is building a **Policy Overview Dashboard**.
- They need a **Backend-for-Frontend (BFF) service** to **aggregate, transform and serve** policy data.
- **Your task:** design and implement that BFF service.
- It sits between the front-end and the downstream systems: a **database**, a **cache**, and a **message broker**.
- It must be **production-quality**, ready for a pull-request review by senior engineers.

| Item | Value |
|---|---|
| Stack (choose one) | C# / .NET (CDP platform) **or Java / Spring Boot (Commercial Insurance)**, both equally valid |
| Chosen stack | **Java 25 + Spring Boot 3.5.x, PostgreSQL, Liquibase, Caffeine cache, Kafka** (JDK version and migration tool are not prescribed by the brief) |
| Time | The brief suggests 2–3 hours with a 5-hour cap. **Not tracked for this submission, so not a planning constraint here.** |
| AI | Build it with Claude (or a similar LLM). AI is your primary working interface |

---

## 2. Contract-first API (REQUIRED)

- Write an **OpenAPI 3.x** spec **before** implementing any endpoint.
- Use it to **generate server stubs or drive the build**.
- Treat it as the **single source of truth**.

### Four core endpoints

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/api/v1/policies` | List with pagination, sorting, filtering and free-text search |
| `GET` | `/api/v1/policies/{id}` | Get a single policy by ID |
| `PATCH` | `/api/v1/policies/flag` | Bulk-flag policies for review (body: array of policy IDs) |
| `GET` | `/api/v1/policies/summary` | Counts by status, premium by line of business, policies expiring soon, flagged count |

### List endpoint parameters

- `page`, `size`
- `sort`: e.g. `premiumAmount,desc` (the video shows `sort=premiumAmount.desc`; pick one format and document it)
- Filters: `status`, `lineOfBusiness`, `region`, effective-date range (`effectiveDateFrom`, `effectiveDateTo`)
- Free-text search (`q`) across **policyNumber**, **policyholderName** and **underwriter**

---

## 3. Database integration (REQUIRED)

- Relational database, schema managed through **migrations** (no specific tool prescribed; we use Liquibase).
- **SQL Server preferred** (matches the CDP production stack on Azure SQL). PostgreSQL or SQLite are acceptable for local development.
- **Our choice: PostgreSQL** (decision D2 in `NOTES.md`, including how it would move to Azure SQL).
- Seed **at least 200 realistic policy records**, covering every status, line of business and APAC region, with a realistic spread of dates and premium amounts.

### Policy schema (14 fields)

| Field | Type | Notes |
|---|---|---|
| `id` | UUID | Primary key |
| `policyNumber` | String | Unique, format `POL-XXXXXX` |
| `policyholderName` | String | Realistic APAC names |
| `lineOfBusiness` | Enum | `PROPERTY`, `CASUALTY`, `A_AND_H` (Accident & Health), `MARINE` |
| `status` | Enum | `ACTIVE`, `EXPIRED`, `PENDING`, `CANCELLED` |
| `premiumAmount` | Decimal | 1,000 – 5,000,000 |
| `currency` | String | USD, SGD, HKD, AUD, JPY, THB |
| `effectiveDate` | Date | |
| `expiryDate` | Date | |
| `region` | String | 8 APAC regions |
| `underwriter` | String | |
| `flaggedForReview` | Boolean | Default `false` |
| `createdAt` | Timestamp | |
| `updatedAt` | Timestamp | |

---

## 4. Clean architecture and performance (REQUIRED)

- Layers: **API** (controllers, contract) → **Service** (use cases, orchestration) → **Domain** (business rules) ← **Infrastructure** (database, messaging).
- **Dependencies point inward.** Infrastructure details must **never** leak into the domain or service layers.
- **Performance:** list and detail endpoints must respond in **under 300 ms at p95 with 50 concurrent sessions**.

---

## 5. Production-ready backend (REQUIRED)

- **Test automation**: unit and integration tests with meaningful coverage, at the standard a senior engineer expects in a PR.
- Cross-cutting concerns:
  - Logging
  - Error handling
  - Health checks
  - Externalised configuration
  - API documentation
  - Runnable local setup

---

## 6. Caching and Kafka (**in scope: we treat these as mandatory**)

> The brief labels these "bonus / optional". **We deliberately treat both as required** and demo them live, because they are the parts of a BFF most like production (consistency, invalidation, idempotency). Recorded as decision D13 in `NOTES.md`.

1. **Caching**: for summary statistics or policy listings, with a **clear invalidation strategy** (when and how cached data is refreshed).
2. **Kafka integration**:
   - **Producer**: publishes an event when policies are flagged for review.
   - **Consumer**: listens for policy status changes.
   - **Idempotent** consumer handling and a **well-defined event schema**.

---

## 7. Engineering principles (shown in the structure, not as a checklist)

DRY · SOLID · Twelve-factor configuration · Contract-first thinking

---

## 8. What you submit (deliverables)

1. **Git repository** with a meaningful commit history that shows your development process.
   No hosting platform is named. **Our approach:** a repository on the developer's **personal GitHub account**, pushed after every phase. The repo link is shared with the examiner.
2. **Working service** that starts locally, ideally with a single `docker compose up`.
3. **OpenAPI specification** as the API contract (a YAML or JSON file).
4. **AI working journal**: a prompt log showing what you **accepted, challenged and overrode**, with brief reasoning. A running notes file committed alongside the code is fine.
5. **Supporting documentation**: architecture decisions, design rationale, trade-offs and diagrams.
6. **30-minute walkthrough** with the hiring panel.

---

## 9. Scoring (backend total: 65 points)

| Area | Points | What it covers |
|---|---|---|
| Planning, Architecture & Design Thinking | **15** | Upfront plan, design decisions, trade-offs weighed |
| Service & API Design | **10** | Clear endpoints, contracts, error handling |
| Clean Architecture & Engineering Discipline | **15** | Layering, separation of concerns, readable code |
| Backend Test Automation | **8** | Unit and integration tests, meaningful coverage |
| Data & Integration Implementation | **12** | Data model, persistence, service integration |
| Backend Functional Completeness | **5** | Required features working end to end |

> **Planning plus clean architecture make up 30 of the 65 points; functional completeness is only 5.** How you design and engineer the service counts for more than how many features you finish.

---

## 10. Walkthrough (30 min, as important as the code)

- **Your presentation (15 min):** architecture and key decisions, a demo of the running service, what you built, what you prioritised, and why.
- **Panel Q&A (15 min):** technical deep-dives, "why not X?" questions, trade-off discussions. The panel will probe your **architectural decisions and your AI collaboration process**.
- Be ready to explain what you chose **not** to build, the shortcuts you took, and what you would do differently with more time.
- A final video interview follows once the examiner is happy with the submission.

---

## 11. What the panel is looking for

| Do | Avoid |
|---|---|
| Prioritise ruthlessly: decide what to build and what to leave out | Chasing a finished product (it isn't expected) |
| Quality over volume: well-engineered and well-prioritised | A sloppy but complete submission |
| Direct, challenge and override the AI. You sign off every line | Accepting AI output unread |

---

## 12. Repository expectations (from the "How to Structure" video)

Examiners usually spend **less than 10 minutes** on a submission. Structure is the first thing they judge.

**Recommended shape (8 things):**

```
README.md                      1. Overview, architecture, setup, API reference, testing
src/ api/ domain/ service/ infrastructure/   2. Clearly layered source tree
test/                          3. Tests that pass
resources/ application.yml, db/changelog/, openapi/   4. Config, migrations, API contract
                               (the video shows db/migration/; Liquibase convention is db/changelog/)
docker-compose.yml             5. One-command local setup
NOTES.md                       6. Decisions & assumptions
prompts/                       7. LLM prompt log (every prompt file you used)
.claude/ai-journal.md          8. Claude AI journal, shared with the examiner
```

**What the examiner is silently asking:**
- Can I run this in under 5 minutes?
- Is the architecture obvious from the folder names alone?
- Are decisions explained, not just assumed?
- Do the tests actually pass?

**Common mistakes that cost points:** no README (or a one-line one), one giant class doing everything, secrets or credentials committed, no tests (or tests that don't run), loose files like `final_v2_FINAL_copy.zip` in the root.

**Professional habits:** consistent naming, a `.gitignore` in place, commit messages that describe intent (not just "update" or "fix").

**Five things to make unmistakable:** Architecture (a short diagram) · Assumptions (written down) · Testing (coverage + how to run) · Deployment (one clear command) · Documentation (part of the deliverable).

**Working rules:** build with Claude · save and include every prompt file · time-box the work · iterate freely · submit only when it's examiner-ready.
