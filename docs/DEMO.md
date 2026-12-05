# Demo script (≈ 8 minutes)

> Skeleton. Claude completes it in **phase 10** (`prompts/10-finalize.md`) with the exact commands and real expected output. Rehearse it once from a clean start before the walkthrough.
> Every command should work in bash **and** PowerShell (or show both versions).

## 0. Start clean

```bash
docker compose down -v
docker compose --profile tools up --build
```

**Expect:** `db`, `kafka`, `app` and `kafka-ui` are healthy. `http://localhost:8080/actuator/health` returns `UP`.

| URL | What |
|---|---|
| http://localhost:8080/swagger-ui.html | API docs |
| http://localhost:8081 | Kafka UI |
| http://localhost:8080/actuator/caches | Cache contents |

## 1. Core endpoints

| Step | Command | Expected |
|---|---|---|
| List with filters + sort | _TODO: curl list?status=ACTIVE&region=…&sort=premiumAmount,desc&size=5_ | _TODO_ |
| Free-text search | _TODO: curl list?q=…_ | _TODO_ |
| Get by ID | _TODO_ | _TODO_ |
| Validation error | _TODO: e.g. size=500_ | 400 `ProblemDetail` with correlationId |
| Not found | _TODO: random UUID_ | 404 `ProblemDetail` |

## 2. Caching

| Step | Command | Expected |
|---|---|---|
| Summary, 1st call | `curl localhost:8080/api/v1/policies/summary` | Log line `summary cache MISS – computing (expiringWithinDays=30)` |
| Summary, 2nd call | same | **No** MISS log; same `generatedAt`; faster (≈ 230 ms → 20 ms on the 100k-row perf data) |
| Watch the log | `docker compose logs app \| grep "summary cache"` (PowerShell: `docker compose logs app \| Select-String "summary cache"`) | One MISS per computed summary, `summary cache evicted` after a flag |
| Inspect the cache | `curl localhost:8080/actuator/caches` | `policySummary` listed |
| Hit / miss metrics | `curl "localhost:8080/actuator/metrics/cache.gets?tag=cache:policySummary&tag=result:hit"` (and `result:miss`) | hit count ≥ 1 |

In PowerShell use `curl.exe` (plain `curl` is an alias for `Invoke-WebRequest`). The TTL is 60 s (`SUMMARY_CACHE_TTL`): wait longer than that between calls and you will see a MISS without any write.

## 3. Flag → event → cache eviction

| Step | Command | Expected |
|---|---|---|
| Flag 3 IDs (1 new, 1 already flagged, 1 unknown) | _TODO: curl -X PATCH /flag_ | One ID in each of `flaggedIds`, `alreadyFlaggedIds`, `notFoundIds` |
| See the events | Kafka UI → topic `policy.flagged-for-review.v1`, or _TODO: console-consumer command_ | **Exactly 1** event (only the newly flagged policy), keyed by policyId |
| Summary again | `curl localhost:8080/api/v1/policies/summary` | Log `summary cache evicted`, then a MISS; `flaggedCount` is 1 higher and `generatedAt` is new |

## 4. Status-change consumer (idempotency)

| Step | Command | Expected |
|---|---|---|
| Send the event | _TODO: console-producer command with a fixed eventId_ | Policy status updated; summary evicted |
| Send the **same** event again | same command | Log `duplicate event skipped eventId=…`; no second update |
| Verify | _TODO: curl get by id_ | New status shown |
| Invalid transition (e.g. a CANCELLED policy → ACTIVE) | _TODO_ | Not applied; lands in `policy.status-changed.v1.DLT` with the reason header |
| Malformed payload | _TODO_ | Lands in the DLT without retries |

## 5. Tests and performance (show, don't run live)

- `./mvnw verify` result and the coverage report location: _TODO_
- k6 p95 numbers: see `docs/PERFORMANCE.md`

## Talking points

- Why the cache is evicted rather than updated
- What happens if Kafka is down after commit, and why the outbox pattern is the fix
- How `processed_event` makes the consumer effectively-once
- Why a conditional UPDATE for flagging and `@Version` for the consumer (D16)
- Why ordering relies on the partition key rather than timestamps (D17)
