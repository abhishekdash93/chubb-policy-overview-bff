package com.chubb.apac.policy.domain.exception;

import java.util.UUID;

/**
 * Another consumer recorded this event ID first (the race in A9). The transaction that hit it rolls
 * back; the caller treats the event as a duplicate: logged and acknowledged, never retried or sent
 * to the DLT.
 */
public class DuplicateEventException extends RuntimeException {

    private final UUID eventId;

    public DuplicateEventException(UUID eventId, Throwable cause) {
        super("Event " + eventId + " was already processed.", cause);
        this.eventId = eventId;
    }

    public UUID getEventId() {
        return eventId;
    }
}
