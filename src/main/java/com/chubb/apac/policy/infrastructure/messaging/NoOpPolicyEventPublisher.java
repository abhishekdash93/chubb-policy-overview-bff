package com.chubb.apac.policy.infrastructure.messaging;

import com.chubb.apac.policy.domain.model.PolicyFlaggedEvent;
import com.chubb.apac.policy.domain.port.PolicyEventPublisher;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Stands in for Kafka when {@code app.messaging.enabled=false}: events are dropped (logged at DEBUG). */
@Component
@ConditionalOnProperty(name = "app.messaging.enabled", havingValue = "false")
class NoOpPolicyEventPublisher implements PolicyEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(NoOpPolicyEventPublisher.class);

    @Override
    public void publishFlagged(List<PolicyFlaggedEvent> events) {
        log.debug("messaging disabled: {} flagged event(s) not published", events.size());
    }
}
