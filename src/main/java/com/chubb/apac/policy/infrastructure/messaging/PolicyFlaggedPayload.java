package com.chubb.apac.policy.infrastructure.messaging;

import java.util.UUID;

/** Payload of {@code PolicyFlaggedForReview} (schema version 1). {@code reason} may be null. */
public record PolicyFlaggedPayload(UUID policyId, String policyNumber, String reason) {

    public static final String EVENT_TYPE = "PolicyFlaggedForReview";
    public static final int SCHEMA_VERSION = 1;
}
