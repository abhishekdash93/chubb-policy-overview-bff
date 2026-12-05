package com.chubb.apac.policy.domain.port;

import com.chubb.apac.policy.domain.exception.DuplicateEventException;
import java.time.Instant;
import java.util.UUID;

/** IDs of consumed events, for the idempotent status-change consumer (A9). */
public interface ProcessedEventRepository {

    /** Whether the event was already processed (the fast path for ordinary redeliveries). */
    boolean exists(UUID eventId);

    /**
     * Records the event in the caller's transaction, immediately (not deferred to commit).
     *
     * @throws DuplicateEventException if another consumer recorded it first; the caller's
     *     transaction can no longer commit and must roll back
     */
    void record(UUID eventId, Instant processedAt);
}
