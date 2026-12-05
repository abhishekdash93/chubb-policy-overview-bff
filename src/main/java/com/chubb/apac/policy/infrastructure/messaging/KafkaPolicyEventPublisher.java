package com.chubb.apac.policy.infrastructure.messaging;

import com.chubb.apac.policy.domain.model.PolicyFlaggedEvent;
import com.chubb.apac.policy.domain.port.PolicyEventPublisher;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executor;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Publishes {@code PolicyFlaggedForReview} after commit (D11), off the request thread (D26).
 *
 * <p>Envelopes are built on the calling thread, where the request's correlation ID is in the MDC. An
 * after-commit hook (the same pattern as the summary cache invalidator) then hands one
 * {@link PublishBatchTask} to the bounded {@code kafkaPublisher} executor; a rollback publishes nothing.
 * An explicit task rather than {@code @Async}, so a full queue can still log every lost event's IDs.
 */
@Component
@ConditionalOnProperty(name = "app.messaging.enabled", havingValue = "true", matchIfMissing = true)
class KafkaPolicyEventPublisher implements PolicyEventPublisher {

    /** Upper bound for one send: max.block.ms (2 s) + delivery.timeout.ms (10 s) + margin. */
    static final Duration SEND_TIMEOUT = Duration.ofSeconds(15);

    private final KafkaOperations<String, Object> kafka;
    private final Executor kafkaPublisher;
    private final Clock clock;

    KafkaPolicyEventPublisher(KafkaOperations<String, Object> kafka,
                              @Qualifier(MessagingConfig.PUBLISHER_EXECUTOR) Executor kafkaPublisher, Clock clock) {
        this.kafka = kafka;
        this.kafkaPublisher = kafkaPublisher;
        this.clock = clock;
    }

    @Override
    public void publishFlagged(List<PolicyFlaggedEvent> events) {
        if (events.isEmpty()) {
            return;
        }
        String correlationId = MDC.get(PublishBatchTask.MDC_KEY);
        List<EventEnvelope<PolicyFlaggedPayload>> envelopes = events.stream()
                .map(event -> new EventEnvelope<>(
                        UUID.randomUUID(),
                        PolicyFlaggedPayload.EVENT_TYPE,
                        PolicyFlaggedPayload.SCHEMA_VERSION,
                        clock.instant(),
                        correlationId,
                        new PolicyFlaggedPayload(event.policyId(), event.policyNumber(), event.reason())))
                .toList();
        PublishBatchTask task = new PublishBatchTask(kafka, envelopes, SEND_TIMEOUT);

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    kafkaPublisher.execute(task);
                }
            });
        } else {
            kafkaPublisher.execute(task);
        }
    }
}
