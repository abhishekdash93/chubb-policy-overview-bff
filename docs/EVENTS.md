# Events — Kafka topics, schemas and delivery guarantees

> Skeleton. Claude fills this in during **phase 9** (`prompts/09-kafka.md`). Keep it in step with the code.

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

```json
{
  "eventId": "TODO",
  "eventType": "PolicyFlaggedForReview",
  "schemaVersion": 1,
  "occurredAt": "TODO",
  "correlationId": "TODO",
  "payload": {
    "policyId": "TODO",
    "policyNumber": "POL-000000",
    "reason": "TODO"
  }
}
```

**When it's published:** after the flag transaction commits (`@TransactionalEventListener(AFTER_COMMIT)`). It's only published for policies that were *newly* flagged; policies already flagged produce no event (NOTES A2).

## `PolicyStatusChanged` (consumed)

```json
{
  "eventId": "TODO",
  "eventType": "PolicyStatusChanged",
  "schemaVersion": 1,
  "occurredAt": "TODO",
  "correlationId": "TODO",
  "payload": {
    "policyId": "TODO",
    "newStatus": "CANCELLED"
  }
}
```

## Delivery guarantees and idempotency

- **Producer:** at-least-once after commit, published off the request thread (`@Async`, bounded executor); after the first failed send in a batch the rest are logged as lost rather than attempted (D26). **Known gap:** if Kafka is down after the commit, the event is lost; the failure is logged at ERROR with `eventId`, `policyId` and `correlationId`. The fix is the transactional outbox pattern (see "Future work").
- **Consumer:** at-least-once delivery, made **effectively-once** by the `processed_event(event_id PK, processed_at)` table. An existence check skips ordinary redeliveries. Otherwise the row is inserted **first**, in the same transaction as the status update. If two consumers race, the primary-key violation rolls that transaction back (Postgres aborts it), and the listener treats it as a duplicate: logged, acknowledged, never retried or sent to the DLT. Retention: 30 days, cleanup job not built (NOTES).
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
- Retry/backoff exact values: _TODO (phase 9)_
- **Side effects:** a consumed status change evicts the summary cache (see `docs/ARCHITECTURE.md` → Caching).

## Schema evolution

- Additive, optional fields keep the same version.
- Breaking changes create a new version and topic (`.v2`), and both run in parallel during migration.

## Future work

- Transactional outbox + relay (or Debezium CDC) for guaranteed publishing
- Schema Registry (Avro/JSON Schema) with compatibility checks
