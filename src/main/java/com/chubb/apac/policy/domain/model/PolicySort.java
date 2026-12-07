package com.chubb.apac.policy.domain.model;

import java.util.Objects;

/**
 * One sort key (D9: exactly one key, direction required). The persistence adapter always adds the
 * policy ID as a tie-breaker so offset pages are stable.
 */
public record PolicySort(PolicySortField field, SortDirection direction) {

    /** Newest first: the natural dashboard view. */
    public static final PolicySort DEFAULT = new PolicySort(PolicySortField.EFFECTIVE_DATE, SortDirection.DESC);

    public PolicySort {
        Objects.requireNonNull(field, "field");
        Objects.requireNonNull(direction, "direction");
    }
}
