package com.chubb.apac.policy.infrastructure.messaging;

import com.chubb.apac.policy.domain.exception.DuplicateEventException;
import com.chubb.apac.policy.domain.model.StatusChangeOutcome;
import com.chubb.apac.policy.service.PolicyStatusChangeService;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Consumes {@code PolicyStatusChanged} (A9). Validates the envelope, then applies it through
 * {@link PolicyStatusChangeService}, which owns the transaction.
 *
 * <p>A racing duplicate ({@link DuplicateEventException}) arrives here only after the service's
 * transaction has rolled back, so it is caught outside it, logged like any duplicate and acknowledged:
 * never retried and never dead-lettered. Every other exception goes to the error handler (retry or DLT).
 */
@Component
@ConditionalOnProperty(name = "app.messaging.enabled", havingValue = "true", matchIfMissing = true)
class PolicyStatusChangedListener {

    private static final Logger log = LoggerFactory.getLogger(PolicyStatusChangedListener.class);

    private final PolicyStatusChangeService service;

    PolicyStatusChangedListener(PolicyStatusChangeService service) {
        this.service = service;
    }

    @KafkaListener(topics = KafkaTopics.POLICY_STATUS_CHANGED)
    void onStatusChanged(ConsumerRecord<String, EventEnvelope<PolicyStatusChangedPayload>> record) {
        // An invalid envelope throws before anything is logged here; ConsumerFailureLogger reports it.
        EventEnvelope<PolicyStatusChangedPayload> event = validate(record.value());
        if (event.correlationId() != null) {
            MDC.put(PublishBatchTask.MDC_KEY, event.correlationId());
        }
        long started = System.nanoTime();
        try {
            log.info("status change event received eventId={} policyId={} newStatus={} partition={} offset={} occurredAt={}",
                    event.eventId(), event.payload().policyId(), event.payload().newStatus(),
                    record.partition(), record.offset(), event.occurredAt());
            StatusChangeOutcome outcome = service.apply(
                    event.eventId(), event.payload().policyId(), event.payload().newStatus());
            switch (outcome) {
                case DUPLICATE -> logDuplicate(event, started);
                case NO_OP -> log.info("status unchanged, event recorded eventId={} policyId={} status={} durationMs={}",
                        event.eventId(), event.payload().policyId(), event.payload().newStatus(), elapsedMs(started));
                case APPLIED -> log.info("status change applied eventId={} policyId={} newStatus={} durationMs={}",
                        event.eventId(), event.payload().policyId(), event.payload().newStatus(), elapsedMs(started));
            }
        } catch (DuplicateEventException e) {
            logDuplicate(event, started); // lost the race: the other consumer applied it
        } finally {
            MDC.remove(PublishBatchTask.MDC_KEY);
        }
    }

    private static void logDuplicate(EventEnvelope<PolicyStatusChangedPayload> event, long started) {
        log.info("duplicate event skipped eventId={} policyId={} durationMs={}",
                event.eventId(), event.payload().policyId(), elapsedMs(started));
    }

    private static long elapsedMs(long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }

    /** Well-formed JSON that is not a usable v1 {@code PolicyStatusChanged} event. Not retryable. */
    static EventEnvelope<PolicyStatusChangedPayload> validate(EventEnvelope<PolicyStatusChangedPayload> event) {
        if (event == null) {
            throw new InvalidEventException("empty message");
        }
        if (event.eventId() == null) {
            throw new InvalidEventException("eventId is missing");
        }
        if (!PolicyStatusChangedPayload.EVENT_TYPE.equals(event.eventType())) {
            throw new InvalidEventException("eventType must be " + PolicyStatusChangedPayload.EVENT_TYPE
                    + ", was " + event.eventType());
        }
        if (event.schemaVersion() != PolicyStatusChangedPayload.SCHEMA_VERSION) {
            throw new InvalidEventException("unsupported schemaVersion " + event.schemaVersion());
        }
        if (event.payload() == null || event.payload().policyId() == null || event.payload().newStatus() == null) {
            throw new InvalidEventException("payload.policyId and payload.newStatus are required");
        }
        return event;
    }
}
