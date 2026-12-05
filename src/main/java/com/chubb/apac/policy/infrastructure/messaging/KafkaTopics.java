package com.chubb.apac.policy.infrastructure.messaging;

/** Topic names (D21). The version suffix changes only on a breaking schema change (docs/EVENTS.md). */
public final class KafkaTopics {

    public static final String POLICY_FLAGGED = "policy.flagged-for-review.v1";
    public static final String POLICY_STATUS_CHANGED = "policy.status-changed.v1";
    /** Dead-letter topic: source topic + {@code .DLT} (D21); set explicitly in {@link MessagingConfig}. */
    public static final String POLICY_STATUS_CHANGED_DLT = POLICY_STATUS_CHANGED + ".DLT";

    private KafkaTopics() {
    }
}
