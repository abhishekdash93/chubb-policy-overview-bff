# Performance

## Target

List and detail endpoints: **p95 < 300 ms with 50 concurrent sessions** (from the brief).

> This run happens in **phase 7**, before caching (phase 8) and Kafka (phase 9) exist. Phase 10 re-runs it against the full stack and updates this page.

## How to run

The test needs the `perf` dataset (~100k rows, D25), which is only loaded into a **fresh** database volume:

```bash
docker compose down -v                                   # drops the local DB volume (demo data only)
LIQUIBASE_CONTEXTS=seed,perf docker compose up --build -d
# wait until `docker compose ps` shows the app as (healthy); the first start loads the 100k rows
```

Then run k6, either installed natively:

```bash
k6 run perf/policies-load.js
```

or from the official image, with nothing to install (works on Docker Desktop and Linux):

```bash
docker run --rm -i --add-host=host.docker.internal:host-gateway \
  -e BASE_URL=http://host.docker.internal:8080 grafana/k6 run - < perf/policies-load.js
```

`BASE_URL` defaults to `http://localhost:8080`. If port 5432 is taken by a local PostgreSQL, set `POSTGRES_PORT` (e.g. `POSTGRES_PORT=5433`) for the compose command; the app container always reaches the database on `db:5432`.

## Scenario (`perf/policies-load.js`)

| Item | Value |
|---|---|
| Load | 10 s ramp-up to **50 VUs**, then **60 s at 50 VUs** |
| Think time | 0.2–0.8 s between actions per VU (a dashboard user, not a tight loop) |
| Mix | **60 % list**, **40 % detail** |
| List calls | random page (0–19), size (20/50/100), sort (all whitelisted fields); random multi-value `status`, `lineOfBusiness`, `region` filters; `q` text search in 20 % of calls (names, company fragments, a policy number prefix, one term with no match); `flagged=true` and `expiringWithinDays` in 10 % each |
| Detail calls | random IDs from 500 real policies collected in `setup()` (spread over the whole table) |
| Thresholds | `http_req_duration p(95)<300` overall **and per endpoint** (`{endpoint:list}`, `{endpoint:detail}`), `http_req_failed rate<0.01` |
| Checks | status 200; list returns a `content` array; detail returns the requested ID |

## Environment

| Item | Value |
|---|---|
| Machine | _TODO (CPU model / RAM)_ |
| Docker | Docker Desktop, Engine 29.10.1; VM with 12 CPUs and 7.6 GiB RAM; no container limits set |
| App | `eclipse-temurin:25-jre` image, `-XX:MaxRAMPercentage=75`, Hikari pool 10 connections (default, shared by all 50 sessions), `open-in-view=false` |
| Database | `postgres:17-alpine`, default configuration |
| Dataset | 100,240 rows (`seed` + `perf` contexts, D25) |
| k6 | `grafana/k6` image on the same machine (load generator and system under test share the CPUs) |

## Results

| Endpoint | Requests | p50 | p95 | p99 | Errors |
|---|---|---|---|---|---|
| `GET /api/v1/policies` | | | | | |
| `GET /api/v1/policies/{id}` | | | | | |
| `GET /api/v1/policies/summary` (cached, phase 10 re-run) | | | | | |

<details><summary>Raw k6 summary</summary>

```
TODO: paste k6 output
```
</details>

## What makes it fast

- An index on every filter and sort column, plus a unique policy number; detail is a primary-key lookup
- Page size capped at 100 (D8); `id` tie-breaker keeps paging deterministic (D9)
- `open-in-view=false`: a connection is held only for the service call, so 10 pooled connections serve 50 sessions
- Summary aggregated in SQL with `GROUP BY` (D6); cached from phase 8 (D10)

## Known limits and the scale path

- **Text search (`q`)** is `lower(col) LIKE '%…%'` over policy number, policyholder name and underwriter (A5, portable SQL). A leading wildcard **can't use a B-tree index**, so each `q` call scans the table. At ~100k rows that is fine (it is inside the list p95), but it grows linearly with the data. The scale path is a **`pg_trgm` GIN index** on those columns (`CREATE EXTENSION pg_trgm; CREATE INDEX … USING gin (lower(policyholder_name) gin_trgm_ops)`), which Postgres uses for `LIKE '%…%'`. It is Postgres-specific, so it would be a separate, clearly marked changeset.
- **Offset pagination** gets slower for deep pages (the database still walks the skipped rows). Keyset/cursor pagination is the fix (D8, future work).
- **`COUNT(*)` for `totalElements`** runs on every list call; with millions of rows, an estimated or capped count would be the next step.
- Further: read replica for the list/summary traffic, response compression.
