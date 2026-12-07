package com.chubb.apac.policy.infrastructure.messaging;

import com.chubb.apac.policy.domain.model.PolicyStatus;
import java.util.UUID;

/** Payload of {@code PolicyStatusChanged} (schema version 1). An unknown status fails deserialisation. */
public record PolicyStatusChangedPayload(UUID policyId, PolicyStatus newStatus) {

    public static final String EVENT_TYPE = "PolicyStatusChanged";
    public static final int SCHEMA_VERSION = 1;
}
