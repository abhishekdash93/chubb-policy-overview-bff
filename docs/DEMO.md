# Demo script (≈ 8 minutes)

> Every command and output below was run against a fresh `docker compose --profile tools up --build` on 2026-12-05 (seed data only, 240 rows). Rehearse it once from a clean start before the walkthrough.
> Commands are bash. **PowerShell:** use `curl.exe` instead of `curl` (plain `curl` is an alias for `Invoke-WebRequest`). The `docker compose exec` lines work unchanged in both shells.
> **Git Bash on Windows:** run `export MSYS_NO_PATHCONV=1` first, otherwise Git Bash rewrites `/opt/kafka/...` into a Windows path and `docker compose exec` fails.
> Seed dates are relative to the day the database is created (D24), so dates in your output differ from the ones shown; IDs, counts and amounts are the same on every fresh start.

## 0. Start clean

```bash
docker compose down -v
docker compose --profile tools up --build -d
docker compose ps          # wait until app shows (healthy): ~20 s after the image is built
curl localhost:8080/actuator/health
```

**Expect:** `db`, `kafka` and `app` are `(healthy)`, `kafka-ui` is `Up`. Health returns:

```json
{"status":"UP","groups":["liveness","readiness"],"components":{"db":{"status":"UP"},"diskSpace":{"status":"UP"},"kafka":{"status":"UP"},"livenessState":{"status":"UP"},"ping":{"status":"UP"},"readinessState":{"status":"UP"},"ssl":{"status":"UP"}}}
```

| URL | What |
|---|---|
| http://localhost:8080/swagger-ui.html | API docs |
| http://localhost:8081 | Kafka UI |
| http://localhost:8080/actuator/caches | Cache contents |

## 1. Core endpoints

**List with filters + sort** (ACTIVE policies in Singapore, highest premium first):

```bash
curl "localhost:8080/api/v1/policies?status=ACTIVE&region=SINGAPORE&sort=premiumAmount,desc&size=5"
```

**Expect:** 200, 5 items in premium order `POL-046314` (941629.74 SGD), `POL-074807` (880647.52), `POL-060564` (825724.84), `POL-062549` (692763.85), `POL-033944` (426668.32), then `"page":0,"size":5,"totalElements":16,"totalPages":4`. One item in full:

```json
{"id":"ad698436-0a26-49ff-9aa4-60ae01b8e35b","policyNumber":"POL-046314","policyholderName":"Bukit Timah Medical Group Pte Ltd","lineOfBusiness":"CASUALTY","status":"ACTIVE","premiumAmount":941629.74,"currency":"SGD","effectiveDate":"2026-01-19","expiryDate":"2027-01-19","region":"SINGAPORE","underwriter":"Daniel Ong","flaggedForReview":false,"createdAt":"2025-12-08T05:11:04.98125Z","updatedAt":"2025-12-08T05:11:04.98125Z"}
```

Filters are multi-select (D18), e.g. `?status=ACTIVE&status=PENDING&lineOfBusiness=MARINE&flagged=true` → `"totalElements":2`.

**Free-text search** (case-insensitive "contains" over policy number, policyholder and underwriter, A5):

```bash
curl "localhost:8080/api/v1/policies?q=marine&size=5"
```

**Expect:** 200, `"totalElements":8`; the first page is 5 policies of `Kansai Marine Transport Co., Ltd.` (matched on the policyholder name, not the line of business).

**Get by ID:**

```bash
curl -i localhost:8080/api/v1/policies/1028cd9a-3ab2-40c3-9b66-a9d4f28179f2
```

**Expect:** 200 with an `X-Correlation-Id` response header (generated when the request had none):

```json
{"id":"1028cd9a-3ab2-40c3-9b66-a9d4f28179f2","policyNumber":"POL-057945","policyholderName":"PT Surabaya Steel Fabrication","lineOfBusiness":"CASUALTY","status":"ACTIVE","premiumAmount":1400248.19,"currency":"USD","effectiveDate":"2026-12-03","expiryDate":"2027-12-03","region":"INDONESIA","underwriter":"Maya Sari","flaggedForReview":false,"createdAt":"2026-11-13T22:09:04.98125Z","updatedAt":"2026-11-13T22:09:04.98125Z"}
```

**Validation error** (page size above the cap of 100, D8):

```bash
curl -i -H "X-Correlation-Id: demo-bad-1" "localhost:8080/api/v1/policies?size=500"
```

**Expect:** `400`, `Content-Type: application/problem+json`, the correlation ID echoed in the header and the body:

```json
{"type":"about:blank","title":"Bad Request","status":400,"detail":"Request validation failed.","instance":"/api/v1/policies","correlationId":"demo-bad-1","errors":[{"field":"size","message":"must be less than or equal to 100"}]}
```

A sort without a direction is also a 400 (D9): `?sort=premiumAmount` → `"errors":[{"field":"sort","message":"must match \"^[a-zA-Z]+,(asc|desc)$\""}]`.

**Not found:**

```bash
curl -i localhost:8080/api/v1/policies/00000000-0000-4000-8000-000000000000
```

**Expect:** `404`, `application/problem+json`:

```json
{"type":"about:blank","title":"Not Found","status":404,"detail":"Policy 00000000-0000-4000-8000-000000000000 was not found.","instance":"/api/v1/policies/00000000-0000-4000-8000-000000000000","correlationId":"1f33ea05-…"}
```

## 2. Caching

| Step | Command | Expected |
|---|---|---|
| Summary, 1st call | `curl localhost:8080/api/v1/policies/summary` | Log line `summary cache MISS – computing (expiringWithinDays=30)` |
| Summary, 2nd call | same | **No** MISS log; same `generatedAt`; faster (measured on the seed: 63 ms → 8 ms; the gap is wider on the 100k-row perf data) |
| Watch the log | `docker compose logs app \| grep "summary cache"` (PowerShell: `docker compose logs app \| Select-String "summary cache"`) | One MISS per computed summary, `summary cache evicted` after a flag |
| Inspect the cache | `curl localhost:8080/actuator/caches` | `{"cacheManagers":{"cacheManager":{"caches":{"policySummary":{"target":"com.github.benmanes.caffeine.cache.BoundedLocalCache$BoundedLocalManualCache"}}}}}` |
| Hit metric | `curl "localhost:8080/actuator/metrics/cache.gets?tag=cache:policySummary&tag=result:hit"` | `"measurements":[{"statistic":"COUNT","value":1.0}]` after the two calls (one more per extra call) |
| Miss metric | same with `result:miss` | `"value":1.0` |

The first summary response on a fresh start (abridged; `premiumByLineOfBusiness` has 24 LoB × currency rows, A4):

```json
{"countsByStatus":[{"status":"ACTIVE","count":136},{"status":"EXPIRED","count":36},{"status":"PENDING","count":25},{"status":"CANCELLED","count":43}],
 "premiumByLineOfBusiness":[{"lineOfBusiness":"A_AND_H","currency":"AUD","total":3502897.05}, …],
 "expiringSoon":{"withinDays":30,"count":22},"flaggedCount":12,"generatedAt":"2026-12-05T05:33:25.115028442Z"}
```

The TTL is 60 s (`SUMMARY_CACHE_TTL`): wait longer than that between calls and you will see a MISS without any write.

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

**Expect:** 200 with the three lists (A2):

```json
{"flaggedIds":["1ecddcbe-13dc-4fa7-9846-4e18fb4f0e9c"],"alreadyFlaggedIds":["74607ac0-1301-466a-b3c3-97b20299eb4b"],"notFoundIds":["00000000-0000-4000-8000-000000000000"]}
```

**See the events.** Use Kafka UI → topic `policy.flagged-for-review.v1`, or run this (same command in bash and PowerShell; stop with Ctrl+C):

```bash
docker compose exec kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server localhost:9092 --topic policy.flagged-for-review.v1 --from-beginning --property print.key=true
```

**Expect:** **exactly 1** event (key, tab, value). The already-flagged and unknown IDs produce none:

```
1ecddcbe-13dc-4fa7-9846-4e18fb4f0e9c	{"eventId":"e15946e1-…","eventType":"PolicyFlaggedForReview","schemaVersion":1,"occurredAt":"2026-12-05T05:33:31.919381201Z","correlationId":"demo-flag-1","payload":{"policyId":"1ecddcbe-13dc-4fa7-9846-4e18fb4f0e9c","policyNumber":"POL-010473","reason":"Premium unusually high"}}
```

Append `--timeout-ms 5000` to the consumer command to have it exit by itself; it then prints `Processed a total of 1 messages` and a harmless `TimeoutException`.

**Summary recomputes:** `curl localhost:8080/api/v1/policies/summary` → `"flaggedCount":13` (was 12) and a new `generatedAt`. The log sequence (`docker compose logs app | grep -E "summary cache|published"`) is:

```
summary cache MISS – computing (expiringWithinDays=30)     ← section 2
summary cache evicted                                      ← after the flag commit
published PolicyFlaggedForReview eventId=e15946e1-… policyId=1ecddcbe-13dc-4fa7-9846-4e18fb4f0e9c
summary cache MISS – computing (expiringWithinDays=30)     ← summary called again
```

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

**Expect:** `"status":"CANCELLED"` and a new `updatedAt`. Then `curl localhost:8080/api/v1/policies/summary` shows a MISS in the log and the counts moved by exactly one: `ACTIVE 136 → 135`, `CANCELLED 43 → 44`. The app log for steps 1–3:

```
summary cache evicted
status change applied eventId=11111111-1111-4111-8111-111111111111 policyId=1028cd9a-3ab2-40c3-9b66-a9d4f28179f2 newStatus=CANCELLED
duplicate event skipped eventId=11111111-1111-4111-8111-111111111111
summary cache MISS – computing (expiringWithinDays=30)
```

**4. Invalid transition** (the policy is now CANCELLED → ACTIVE):

```bash
echo '1028cd9a-3ab2-40c3-9b66-a9d4f28179f2|{"eventId":"22222222-2222-4222-8222-222222222222","eventType":"PolicyStatusChanged","schemaVersion":1,"occurredAt":"2026-12-05T10:01:00Z","correlationId":"demo-status-2","payload":{"policyId":"1028cd9a-3ab2-40c3-9b66-a9d4f28179f2","newStatus":"ACTIVE"}}' | docker compose exec -T kafka /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server localhost:9092 --topic policy.status-changed.v1 --property parse.key=true --property key.separator='|'
```

**Expect:** the event isn't applied (the policy stays CANCELLED). It goes straight to `policy.status-changed.v1.DLT`, with no retries, and its `dlt-reason` header reads `InvalidStatusTransitionException: Policy 1028cd9a-3ab2-40c3-9b66-a9d4f28179f2 cannot move from CANCELLED to ACTIVE.` Nothing is written to the app log for a dead-lettered record, so show it in Kafka UI.

**5. Malformed payload:**

```bash
echo '1028cd9a-3ab2-40c3-9b66-a9d4f28179f2|{not json' | docker compose exec -T kafka /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server localhost:9092 --topic policy.status-changed.v1 --property parse.key=true --property key.separator='|'
```

**Expect:** the message lands in the DLT without retries. It keeps its original bytes (`{not json`), and its `dlt-reason` header reads `malformed payload: SerializationException`.

**6. See the DLT.** The easiest way is Kafka UI → `policy.status-changed.v1.DLT` → a message → Headers. On the command line, run this (verbose: the headers include a stack trace):

```bash
docker compose exec kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server localhost:9092 --topic policy.status-changed.v1.DLT --from-beginning --property print.headers=true
```

**Expect:** 2 records, both keyed `1028cd9a-…`. Besides Spring's `kafka_dlt-*` headers (topic, partition, offset, consumer group, exception class, message and stack trace), each ends with our header and the original value:

```
…,kafka_dlt-original-topic:policy.status-changed.v1,…,dlt-reason:InvalidStatusTransitionException: Policy 1028cd9a-3ab2-40c3-9b66-a9d4f28179f2 cannot move from CANCELLED to ACTIVE.	1028cd9a-…	{"eventId":"22222222-2222-4222-8222-222222222222",…,"newStatus":"ACTIVE"}}
…,kafka_dlt-original-topic:policy.status-changed.v1,…,dlt-reason:malformed payload: SerializationException	1028cd9a-…	{not json
```

## 5. Tests and performance (show, don't run live)

- `./mvnw clean verify` (Docker must be running for Testcontainers): **BUILD SUCCESS** in about 2 min 40 s; **144 unit tests** (Surefire) and **52 integration tests** (Failsafe), 0 failures, 0 skipped.
- Coverage: open `target/site/jacoco/index.html` (unit and integration runs merged). Hand-written code: **96.0 % instructions, 86.6 % branches, 94.7 % lines**. The report's total also counts the generated OpenAPI DTOs and is lower (≈ 62 %).
- k6 p95 numbers: see `docs/PERFORMANCE.md`.

## Talking points

- Why the cache is evicted rather than updated
- What happens if Kafka is down after commit, and why the outbox pattern is the fix
- How `processed_event` makes the consumer effectively-once
- Why a conditional UPDATE for flagging and `@Version` for the consumer (D16)
- Why ordering relies on the partition key rather than timestamps (D17)
