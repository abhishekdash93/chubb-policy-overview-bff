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

The seed is deterministic, so these IDs exist after every fresh start: `1ecddcbe-…` is not flagged, `74607ac0-…` is already flagged, and the third ID doesn't exist.

**Flag 3 IDs** (1 new, 1 already flagged, 1 unknown):

```bash
# bash
curl -X PATCH localhost:8080/api/v1/policies/flag -H "Content-Type: application/json" -H "X-Correlation-Id: demo-flag-1" \
  -d '{"policyIds":["1ecddcbe-13dc-4fa7-9846-4e18fb4f0e9c","74607ac0-1301-466a-b3c3-97b20299eb4b","00000000-0000-4000-8000-000000000000"],"reason":"Premium unusually high"}'
```

```powershell
# PowerShell
Invoke-RestMethod -Method Patch http://localhost:8080/api/v1/policies/flag -ContentType 'application/json' `
  -Headers @{ 'X-Correlation-Id' = 'demo-flag-1' } `
  -Body '{"policyIds":["1ecddcbe-13dc-4fa7-9846-4e18fb4f0e9c","74607ac0-1301-466a-b3c3-97b20299eb4b","00000000-0000-4000-8000-000000000000"],"reason":"Premium unusually high"}'
```

**Expect:** `{"flaggedIds":["1ecddcbe-…"],"alreadyFlaggedIds":["74607ac0-…"],"notFoundIds":["00000000-…"]}`.

**See the events.** Use Kafka UI → topic `policy.flagged-for-review.v1`, or run this (same command in bash and PowerShell; stop with Ctrl+C):

```bash
docker compose exec kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server localhost:9092 --topic policy.flagged-for-review.v1 --from-beginning --property print.key=true
```

**Expect:** **exactly 1** event, keyed by `1ecddcbe-…`, with `"correlationId":"demo-flag-1"` and `"policyNumber":"POL-010473"`. The app log shows `published PolicyFlaggedForReview eventId=… policyId=1ecddcbe-…`.

| Step | Command | Expected |
|---|---|---|
| Summary again | `curl localhost:8080/api/v1/policies/summary` | Log `summary cache evicted`, then a MISS; `flaggedCount` is 1 higher and `generatedAt` is new |

> **Git Bash on Windows:** run `export MSYS_NO_PATHCONV=1` first. Otherwise Git Bash rewrites `/opt/kafka/...` into a Windows path and `docker compose exec` fails.

## 4. Status-change consumer (idempotency)

Policy `1028cd9a-3ab2-40c3-9b66-a9d4f28179f2` is ACTIVE in the seed. Each command pipes `key|json` into the console producer, so the same line works in bash and PowerShell.

**1. Send the event** (fixed eventId `1111…`, ACTIVE → CANCELLED):

```bash
echo '1028cd9a-3ab2-40c3-9b66-a9d4f28179f2|{"eventId":"11111111-1111-4111-8111-111111111111","eventType":"PolicyStatusChanged","schemaVersion":1,"occurredAt":"2026-12-05T10:00:00Z","correlationId":"demo-status-1","payload":{"policyId":"1028cd9a-3ab2-40c3-9b66-a9d4f28179f2","newStatus":"CANCELLED"}}' | docker compose exec -T kafka /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server localhost:9092 --topic policy.status-changed.v1 --property parse.key=true --property key.separator='|'
```

**Expect:** the log shows `summary cache evicted`, then `status change applied eventId=11111111-… newStatus=CANCELLED`.

**2. Send the same event again.** Run the same command.

**Expect:** the log shows `duplicate event skipped eventId=11111111-…`. There's no second update.

**3. Verify.** Run `curl localhost:8080/api/v1/policies/1028cd9a-3ab2-40c3-9b66-a9d4f28179f2` (PowerShell: `curl.exe`).

**Expect:** `"status":"CANCELLED"`.

**4. Invalid transition** (the policy is now CANCELLED → ACTIVE):

```bash
echo '1028cd9a-3ab2-40c3-9b66-a9d4f28179f2|{"eventId":"22222222-2222-4222-8222-222222222222","eventType":"PolicyStatusChanged","schemaVersion":1,"occurredAt":"2026-12-05T10:01:00Z","correlationId":"demo-status-2","payload":{"policyId":"1028cd9a-3ab2-40c3-9b66-a9d4f28179f2","newStatus":"ACTIVE"}}' | docker compose exec -T kafka /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server localhost:9092 --topic policy.status-changed.v1 --property parse.key=true --property key.separator='|'
```

**Expect:** the event isn't applied. It goes straight to `policy.status-changed.v1.DLT`, with no retries, and its `dlt-reason` header reads `InvalidStatusTransitionException: Policy … cannot move from CANCELLED to ACTIVE.`

**5. Malformed payload:**

```bash
echo '1028cd9a-3ab2-40c3-9b66-a9d4f28179f2|{not json' | docker compose exec -T kafka /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server localhost:9092 --topic policy.status-changed.v1 --property parse.key=true --property key.separator='|'
```

**Expect:** the message lands in the DLT without retries. It keeps its original bytes (`{not json`), and its `dlt-reason` header reads `malformed payload: SerializationException`.

**6. See the DLT.** The easiest way is Kafka UI → `policy.status-changed.v1.DLT` → a message → Headers. On the command line, run this (verbose: the headers include a stack trace):

```bash
docker compose exec kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server localhost:9092 --topic policy.status-changed.v1.DLT --from-beginning --property print.headers=true
```

**Expect:** 2 records, the invalid transition and the malformed payload.

## 5. Tests and performance (show, don't run live)

- `./mvnw verify` result and the coverage report location: _TODO_
- k6 p95 numbers: see `docs/PERFORMANCE.md`

## Talking points

- Why the cache is evicted rather than updated
- What happens if Kafka is down after commit, and why the outbox pattern is the fix
- How `processed_event` makes the consumer effectively-once
- Why a conditional UPDATE for flagging and `@Version` for the consumer (D16)
- Why ordering relies on the partition key rather than timestamps (D17)
