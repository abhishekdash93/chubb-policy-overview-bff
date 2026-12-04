# 07 — Docker Compose and performance

- Multi-stage Dockerfile: maven:3-eclipse-temurin-25 build → eclipse-temurin:25-jre runtime, non-root user, container-aware JVM flags, and a HEALTHCHECK on /actuator/health/readiness.
- docker-compose.yml: app depends_on db (service_healthy); env from .env with defaults so `docker compose up --build` works on a fresh clone with no edits (copy .env.example values as defaults).
- Hikari pool sized for 50 concurrent sessions; open-in-view=false.
- perf/policies-load.js (k6), run against the `seed,perf` contexts (~100k rows, D25; document `LIQUIBASE_CONTEXTS=seed,perf docker compose up` with a fresh volume): 50 VUs, 60s, mix of list (random filters/pages/sort) and detail by known IDs (fetched in setup), with thresholds http_req_duration p(95)<300 and http_req_failed rate<0.01.
- Complete the existing docs/PERFORMANCE.md skeleton (how to run, scenario, environment). Leave the results table for me to fill in with real k6 output.
- In docs/PERFORMANCE.md, state that `q` uses `lower(col) LIKE '%…%'`, which can't use a B-tree index (fine at this data size), and name a `pg_trgm` GIN index as the scale path. Note that this run happens before caching and Kafka exist; phase 10 re-runs it.
If p95 fails, explain the cause before changing anything.
