package com.chubb.apac.policy.domain.model;

/** What applying a consumed status-change event did (A9). Failures are exceptions, not outcomes. */
public enum StatusChangeOutcome {
    /** The status changed; the summary cache is evicted after commit. */
    APPLIED,
    /** The policy already had that status: nothing changed, but the event is recorded as processed. */
    NO_OP,
    /** The event ID was already processed: skipped (ordinary redelivery). */
    DUPLICATE
}
