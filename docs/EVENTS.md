# Events — Kafka topics, schemas and delivery guarantees

> Keep this in step with the code (`infrastructure/messaging`). Examples below are real output from the compose stack.

## Topics

| Topic | Direction | Key | Producer / consumer | Purpose |
|---|---|---|---|---|
| `policy.flagged-for-review.v1` | Outbound | `policyId` | Produced by this service | One event per newly flagged policy |
| `policy.status-changed.v1` | Inbound | `policyId` | Consumed by this service | Downstream systems announce a status change |
| `policy.status-changed.v1.DLT` | Dead letter | `policyId` | Written by the error handler | Events that could not be processed after retries |

Partitions: 3 per topic, DLT included (D21). Topics are created by the app; broker auto-create is off. Retention: broker default (7 days).

## Event envelope (all events)

| Field | Type | Description |
|---|---|---|
| `eventId` | UUID | Unique per event; used for idempotency |
| `eventType` | String | e.g. `PolicyFlaggedForReview`, `PolicyStatusChanged` |
| `schemaVersion` | Integer | Starts at `1`; bumped on breaking change (new topic suffix `.v2`) |
| `occurredAt` | ISO-8601 timestamp (UTC) | When the change happened |
| `correlationId` | String | Propagated from `X-Correlation-Id` for tracing |
| `payload` | Object | Event-specific body (below) |

## `PolicyFlaggedForReview` (produced)

Key: `1ecddcbe-13dc-4fa7-9846-4e18fb4f0e9c` (the policyId)

```json
{
  "eventId": "85d9fcd7-709d-4de7-a302-ffa1c3678306",
  "eventType": "PolicyFlaggedForReview",
  "schemaVersion": 1,
  "occurredAt": "2026-12-05T05:06:06.365693439Z",
  "correlationId": "demo-flag-1",
  "payload": {
    "policyId": "1ecddcbe-13dc-4fa7-9846-4e18fb4f0e9c",
    "policyNumber": "POL-010473",
    "reason": "Premium unusually high"
  }
}
```

`reason` is the optional text from the flag request and is `null` when none was given. `correlationId` is the request's `X-Correlation-Id` (or the one the app generated). No Java type headers are sent: the topic and envelope define the type.

**When it's published:** after the flag transaction commits. The publisher adapter registers an after-commit hook and hands one `PublishBatchTask` per request to the bounded `kafkaPublisher` executor (D26). A rollback publishes nothing. It's only published for policies that were *newly* flagged; policies already flagged produce no event (NOTES A2). Each send is logged at INFO as `published PolicyFlaggedForReview eventId=… policyId=…`.

## `PolicyStatusChanged` (consumed)

Key: the policyId (required for per-policy ordering, see below)

```json
{
  "eventId": "11111111-1111-4111-8111-111111111111",
  "eventType": "PolicyStatusChanged",
  "schemaVersion": 1,
  "occurredAt": "2026-12-05T10:00:00Z",
  "correlationId": "demo-status-1",
  "payload": {
    "policyId": "1028cd9a-3ab2-40c3-9b66-a9d4f28179f2",
    "newStatus": "CANCELLED"
  }
}
```

Validation: `eventId`, `payload.policyId` and `payload.newStatus` are required; `eventType` must be `PolicyStatusChanged` and `schemaVersion` must be `1`. `newStatus` must be one of `ACTIVE`, `EXPIRED`, `PENDING`, `CANCELLED`. Unknown extra fields are ignored. Anything else is not retried and goes to the DLT.

## Delivery guarantees and idempotency

- **Producer:** at-least-once after commit, published off the request thread (an explicit `PublishBatchTask` on the bounded `kafkaPublisher` executor: 2 threads, queue 500); after the first failed send in a batch the rest are logged as lost rather than attempted, and a full queue logs every event of the rejected batch as lost (D26). Producer settings: `acks=all`, `max.block.ms=2000`, `request.timeout.ms=5000`, `delivery.timeout.ms=10000`. **Known gap:** if Kafka is down after the commit, the event is lost; the failure is logged at ERROR with `eventId`, `policyId` and `correlationId`. The fix is the transactional outbox pattern (see "Future work").
- **Consumer:** at-least-once delivery, made **effectively-once** by the `processed_event(event_id PK, processed_at)` table. An existence check skips ordinary redeliveries. Otherwise the row is inserted **first**, in the same transaction as the status update. If two consumers race, the primary-key violation rolls that transaction back (Postgres aborts it), and the listener treats it as a duplicate: logged, acknowledged, never retried or sent to the DLT. Retention idea: keep rows 30 days, longer than any Kafka retention or replay window, and delete older ones with a scheduled job. Not built; the table is tiny at this scale (NOTES).
- **Processing rules (NOTES A9):**

  | Situation | Handling |
  |---|---|
  | Valid transition (`PENDING→ACTIVE/CANCELLED`, `ACTIVE→EXPIRED/CANCELLED`) | Apply, record eventId, evict summary cache after commit |
  | Same status as current | No-op; record eventId |
  | Duplicate `eventId` | Skip; log `duplicate event skipped` |
  | Invalid transition (from a terminal state, or backwards) | Not retried → DLT, with the reason header |
  | Unknown policy | Not retried → DLT |
  | Malformed JSON | Not retried → DLT |
  | Transient error / optimistic-lock conflict | 3 retries with exponential backoff → DLT |

- **Ordering:** events are keyed by `policyId`, so they're ordered per policy within a partition. No timestamp comparison against `updatedAt`, because that column also moves when a policy is flagged (NOTES D17).
- **Concurrency:** the consumer updates through the entity's `@Version`; the flag path uses batched per-ID conditional UPDATEs (NOTES D16).
- **Retry/backoff:** `DefaultErrorHandler` with exponential backoff: 3 retries after 500 ms, 1 s and 2 s (`app.messaging.retry.*`), then the DLT. Not retried: invalid transition, unknown policy, invalid envelope and deserialisation errors. A racing duplicate is caught by the listener and acknowledged, so it never reaches the error handler.
- **DLT records:** same key and partition number as the original. A malformed message keeps its original bytes; otherwise the value is the event JSON. Headers: `dlt-reason` (ours: the root cause, e.g. `InvalidStatusTransitionException: Policy … cannot move from CANCELLED to ACTIVE.` or `malformed payload: SerializationException`) plus Spring's `kafka_dlt-original-topic`, `-original-partition`, `-original-offset`, `-original-consumer-group`, `-exception-fqcn`, `-exception-cause-fqcn`, `-exception-message` and `-exception-stacktrace`.
- **Logs** (with the event's `correlationId` in MDC; never the payload):
  - INFO `status change event received eventId=… policyId=… newStatus=… partition=… offset=… occurredAt=…`, then one outcome: `status change applied …`, `status unchanged, event recorded …` or `duplicate event skipped …`, each with `durationMs`.
  - WARN `event processing failed topic=… partition=… offset=… key=… attempt=N reason=…` for every failed attempt (a non-retryable failure has exactly one).
  - WARN `event dead-lettered topic=… partition=… offset=… key=… dlt=….DLT reason=…`, the same text as the `dlt-reason` header.
  - ERROR `dead-letter publish failed, record will be redelivered …` if the DLT send itself fails.
  - A malformed message never reaches the listener, so it has no "received" line, only the two WARNs.
- **Side effects:** a consumed status change evicts the summary cache (see `docs/ARCHITECTURE.md` → Caching).

## Schema evolution

- Additive, optional fields keep the same version.
- Breaking changes create a new version and topic (`.v2`), and both run in parallel during migration.

## Future work

- Transactional outbox + relay (or Debezium CDC) for guaranteed publishing
- Schema Registry (Avro/JSON Schema) with compatibility checks
