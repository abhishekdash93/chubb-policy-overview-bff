package com.chubb.apac.policy.infrastructure.messaging;

import java.time.Instant;
import java.util.UUID;

/**
 * JSON envelope shared by every event (docs/EVENTS.md). {@code eventId} drives consumer idempotency;
 * {@code correlationId} carries the originating request's {@code X-Correlation-Id} for tracing.
 */
public record EventEnvelope<T>(
        UUID eventId,
        String eventType,
        int schemaVersion,
        Instant occurredAt,
        String correlationId,
        T payload) {
}
