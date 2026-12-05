package com.chubb.apac.policy.domain.exception;

import java.util.Set;
import java.util.UUID;

/**
 * A flag request listed the same policy ID more than once. Rejected rather than silently
 * de-duplicated: it usually signals a client selection bug (A2).
 */
public class DuplicatePolicyIdsException extends RuntimeException {

    private final Set<UUID> duplicates;

    public DuplicatePolicyIdsException(Set<UUID> duplicates) {
        super("policyIds contains duplicates: " + duplicates);
        this.duplicates = Set.copyOf(duplicates);
    }

    public Set<UUID> getDuplicates() {
        return duplicates;
    }
}
