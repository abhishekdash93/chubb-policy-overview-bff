# Performance

> Skeleton. Filled in during **phase 7** (`prompts/07-docker-perf.md`). Paste the **real** k6 output; never use estimated numbers.

## Target

List and detail endpoints: **p95 < 300 ms with 50 concurrent sessions** (from the brief).

## How to run

```bash
docker compose down -v
LIQUIBASE_CONTEXTS=seed,perf docker compose up --build -d
k6 run perf/policies-load.js
```

Scenario: 50 virtual users for 60 s, mixing list calls (random filters, pages and sort) with detail calls on known IDs.
Thresholds: `http_req_duration p(95)<300`, `http_req_failed rate<0.01`.

## Environment

| Item | Value |
|---|---|
| Machine | _TODO (CPU / RAM)_ |
| Docker resources | _TODO_ |
| Dataset | ~100k rows (`seed` + `perf` contexts, D25) |

## Results

| Endpoint | Requests | p50 | p95 | p99 | Errors |
|---|---|---|---|---|---|
| `GET /api/v1/policies` | | | | | |
| `GET /api/v1/policies/{id}` | | | | | |
| `GET /api/v1/policies/summary` (cached) | | | | | |

<details><summary>Raw k6 summary</summary>

```
TODO: paste k6 output
```
</details>

## What makes it fast

- Indexes on every filter column, plus a unique policy number
- Page size capped at 100; `open-in-view=false`; Hikari pool sized for 50 sessions
- Summary aggregated in SQL and cached

## Scaling further

Keyset pagination · read replica · response compression · `pg_trgm` GIN index for `q` (today `lower(col) LIKE '%…%'` is a full scan, fine at ~240 rows)
