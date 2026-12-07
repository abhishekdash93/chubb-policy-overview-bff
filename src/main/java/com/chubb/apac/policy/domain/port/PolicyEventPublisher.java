package com.chubb.apac.policy.domain.port;

import com.chubb.apac.policy.domain.model.PolicyFlaggedEvent;
import java.util.List;

/**
 * Announces domain changes to other systems (D11). Implementations publish only <b>after</b> the
 * caller's transaction commits (a rollback publishes nothing), never block the caller, and never
 * throw: by then the change is committed, so a failed publish is logged, not reported (D26).
 */
public interface PolicyEventPublisher {

    /** One event per newly flagged policy, in the given order. An empty list publishes nothing. */
    void publishFlagged(List<PolicyFlaggedEvent> events);
}
