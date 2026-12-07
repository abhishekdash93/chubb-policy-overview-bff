package com.chubb.apac.policy.domain.exception;

import java.util.UUID;

/**
 * A status change the transition table does not allow (A9), e.g. from a terminal state. Retrying
 * cannot help, so the consumer sends the event straight to the DLT. Statuses are held by name:
 * {@code domain.model} already depends on this package, so it cannot depend back on the enum.
 */
public class InvalidStatusTransitionException extends RuntimeException {

    private final UUID policyId;
    private final String from;
    private final String to;

    public InvalidStatusTransitionException(UUID policyId, String from, String to) {
        super("Policy " + policyId + " cannot move from " + from + " to " + to + ".");
        this.policyId = policyId;
        this.from = from;
        this.to = to;
    }

    public UUID getPolicyId() {
        return policyId;
    }

    public String getFrom() {
        return from;
    }

    public String getTo() {
        return to;
    }
}
