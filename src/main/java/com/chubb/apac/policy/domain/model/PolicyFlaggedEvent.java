package com.chubb.apac.policy.domain.model;

import java.util.Objects;
import java.util.UUID;

/**
 * A policy was newly flagged for review (A2). One per policy in {@link FlagResult#flaggedIds()};
 * already-flagged policies produce none. {@code reason} is the optional text from the request.
 */
public record PolicyFlaggedEvent(UUID policyId, String policyNumber, String reason) {

    public PolicyFlaggedEvent {
        Objects.requireNonNull(policyId, "policyId");
        Objects.requireNonNull(policyNumber, "policyNumber");
    }
}
