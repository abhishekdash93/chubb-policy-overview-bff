# 09 — Kafka producer, idempotent consumer and DLT

- Add Kafka (KRaft single node, `apache/kafka` image) to docker-compose with a healthcheck; the app depends on it being healthy. Create the topics at startup as `NewTopic` beans (D21), 3 partitions each (the DLT needs the same count as its source), and disable broker auto-create (`KAFKA_AUTO_CREATE_TOPICS_ENABLE=false`): `policy.flagged-for-review.v1`, `policy.status-changed.v1`, `policy.status-changed.v1.DLT`.
- Event envelope (JSON): eventId (uuid), eventType, schemaVersion, occurredAt, **correlationId** (propagated from X-Correlation-Id), payload. Complete the existing skeleton docs/EVENTS.md: replace every TODO with real values, examples and the retry policy, and keep its structure.
- Producer: topic `policy.flagged-for-review.v1`, key = policyId, one event per **newly** flagged policy (none for `alreadyFlaggedIds`), payload {policyId, policyNumber, reason}, published AFTER_COMMIT via a domain port `PolicyEventPublisher` (implemented in infrastructure/messaging). Log at INFO: `published PolicyFlaggedForReview eventId=… policyId=…`. If the send fails, log at ERROR `publish failed eventId=… policyId=… correlationId=…` with the exception (D11), and don't rethrow, because the DB commit has already happened.
- Consumer: topic `policy.status-changed.v1`, payload {policyId, newStatus}. Implement **exactly the rules in NOTES.md A9 and D16/D17**:
  - Idempotency: insert into `processed_event(event_id PK, processed_at)` (Liquibase `changes/003-create-processed-event.sql`, with a rollback) in the **same transaction** as the status update. A duplicate eventId is skipped, logged at INFO `duplicate event skipped eventId=…`.
  - Transitions: use `PolicyStatus.canTransitionTo` from the domain. Same status → no-op (still recorded as processed). Invalid transition or unknown policy → a non-retryable exception → DLT, with the reason in a header.
  - Malformed payload (deserialisation error) → DLT, not retried (ErrorHandlingDeserializer).
  - Transient errors and `OptimisticLockException` → `DefaultErrorHandler` with 3 retries and exponential backoff → DLT.
  - On success: update the status through the entity (`@Version`), bump updatedAt, and **after commit** evict the summary cache via the phase 8 invalidator.
  - No timestamp comparison with updatedAt (D17).
- `app.messaging.enabled` (default true) lets the core app and the tests run without Kafka.
- Health: Kafka must NOT be in the readiness group (D20); the DB stays in it.
- ITs: use Awaitility (test scope) for async assertions, a unique consumer group per test, and assert DLT records by their headers. No `Thread.sleep`.
- Testcontainers Kafka ITs, with Kafka added as a **singleton container** to `AbstractIntegrationTest` (D12): newly flagged → one event each, already flagged → no event; same eventId twice → applied once (idempotency); invalid transition (e.g. CANCELLED → ACTIVE) → DLT; malformed JSON → DLT; valid change → summary cache evicted.
- Demo support:
  - Add a `kafka-ui` service (image `kafbat/kafka-ui`, port 8081) under compose profile `tools`.
  - In the existing docs/DEMO.md skeleton (sections 3–4), fill in copy-paste commands that work in bash and PowerShell: watch flagged events with `docker compose exec kafka /opt/kafka/bin/kafka-console-consumer.sh …`, and send a status-change event with a fixed eventId using `kafka-console-producer.sh` (send it twice to show idempotency).
