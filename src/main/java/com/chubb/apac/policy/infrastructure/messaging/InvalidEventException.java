package com.chubb.apac.policy.infrastructure.messaging;

/**
 * A well-formed JSON message that is not a valid event (missing fields, wrong type or version).
 * Retrying cannot fix it, so it goes straight to the DLT.
 */
class InvalidEventException extends RuntimeException {

    InvalidEventException(String message) {
        super(message);
    }
}
