package com.chubb.apac.policy.domain.model;

import java.util.EnumSet;
import java.util.Set;

/**
 * Lifecycle status of a policy. Owns the allowed transitions (NOTES.md A9):
 * {@code PENDING → ACTIVE | CANCELLED}, {@code ACTIVE → EXPIRED | CANCELLED};
 * {@code EXPIRED} and {@code CANCELLED} are terminal.
 */
public enum PolicyStatus {
    ACTIVE,
    EXPIRED,
    PENDING,
    CANCELLED;

    /**
     * Whether a policy in this status may move to {@code target}. Staying in the same status is not a
     * transition and returns {@code false}; callers treat it as a no-op (A9).
     */
    public boolean canTransitionTo(PolicyStatus target) {
        return allowedTargets().contains(target);
    }

    public boolean isTerminal() {
        return allowedTargets().isEmpty();
    }

    private Set<PolicyStatus> allowedTargets() {
        return switch (this) {
            case PENDING -> EnumSet.of(ACTIVE, CANCELLED);
            case ACTIVE -> EnumSet.of(EXPIRED, CANCELLED);
            case EXPIRED, CANCELLED -> EnumSet.noneOf(PolicyStatus.class);
        };
    }
}
