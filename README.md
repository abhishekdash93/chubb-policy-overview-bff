# Policy Overview BFF

Backend-for-Frontend service that aggregates, transforms and serves insurance policy data for Chubb APAC's **Policy Overview Dashboard**.

> _Skeleton: finalise in phase 10._

## Overview

- **Stack:** Java 25 · Spring Boot 3.5 · PostgreSQL · Liquibase · OpenAPI 3 (contract-first) · Testcontainers · Caffeine cache · Kafka
- **Endpoints:** list/search policies, get policy, bulk-flag for review, summary statistics
- **Docs:** [Requirements](docs/REQUIREMENTS.md) · [Plan](docs/IMPLEMENTATION_PLAN.md) · [Architecture](docs/ARCHITECTURE.md) · [Decisions & assumptions](NOTES.md) · [AI journal](.claude/ai-journal.md) · [Prompts](prompts/)

## Architecture

_Mermaid diagram + one paragraph on the layer rules. See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)._

## Quick start

```bash
cp .env.example .env        # optional: defaults work out of the box
docker compose up --build
```

| URL | What |
|---|---|
| http://localhost:8080/swagger-ui.html | API docs (from `openapi/policies-api.yaml`) |
| http://localhost:8080/actuator/health | Health |
| http://localhost:8080/actuator/caches | Cache contents (summary cache) |
| http://localhost:8081 | Kafka UI (`docker compose --profile tools up`) |

## API reference

| Method | Path | Description |
|---|---|---|
| GET | `/api/v1/policies` | Paged list; filters `status`, `lineOfBusiness`, `region`, `effectiveDateFrom/To`; search `q`; `sort=field,dir` |
| GET | `/api/v1/policies/{id}` | Single policy |
| PATCH | `/api/v1/policies/flag` | Bulk-flag policy IDs for review |
| GET | `/api/v1/policies/summary` | Counts by status, premium by LoB, expiring soon |

```bash
curl "http://localhost:8080/api/v1/policies?status=ACTIVE&region=Singapore&sort=premiumAmount,desc&size=10"
```

## Configuration

_Table of env vars (DB URL/user/password, Kafka bootstrap, cache TTL, messaging toggle)._

## Testing

```bash
./mvnw clean verify          # unit + integration (needs Docker for Testcontainers)
```
_Coverage numbers, what each test level covers._

## Performance

_k6 result: p95 for list/detail at 50 VUs. See docs/PERFORMANCE.md._

## Caching and events

_What is cached and how it is invalidated; topics, event envelope, idempotency. See [docs/EVENTS.md](docs/EVENTS.md)._

## Demo

_See [docs/DEMO.md](docs/DEMO.md) for a step-by-step walkthrough._

## Trade-offs and what's next

_Link to NOTES.md: "Deliberately not built" and "With more time"._

## AI collaboration

This service was built with Claude Code as the primary working interface. Every prompt is in [`prompts/`](prompts/), and the accept/challenge/override log is in [`.claude/ai-journal.md`](.claude/ai-journal.md).
