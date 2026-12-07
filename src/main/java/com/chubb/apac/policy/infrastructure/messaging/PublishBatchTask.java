package com.chubb.apac.policy.infrastructure.messaging;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.core.KafkaOperations;

/**
 * Publishes the flagged events of one committed flag request, in order, on a {@code kafkaPublisher}
 * thread (D26). After the first failed send the rest are not attempted: each is logged at ERROR as
 * lost, with its IDs, so it can be traced and replayed by hand (D11). Never throws: the flag is
 * already committed. The task is a named type so the executor's rejection handler can log its events.
 */
final class PublishBatchTask implements Runnable {

    private static final Logger log = LoggerFactory.getLogger(PublishBatchTask.class);
    static final String MDC_KEY = "correlationId";

    private final KafkaOperations<String, Object> kafka;
    private final List<EventEnvelope<PolicyFlaggedPayload>> events;
    private final Duration sendTimeout;

    PublishBatchTask(KafkaOperations<String, Object> kafka, List<EventEnvelope<PolicyFlaggedPayload>> events,
                     Duration sendTimeout) {
        this.kafka = kafka;
        this.events = List.copyOf(events);
        this.sendTimeout = sendTimeout;
    }

    List<EventEnvelope<PolicyFlaggedPayload>> events() {
        return events;
    }

    @Override
    public void run() {
        withCorrelationId(() -> {
            for (int i = 0; i < events.size(); i++) {
                EventEnvelope<PolicyFlaggedPayload> event = events.get(i);
                try {
                    // Bounded by the producer's max.block.ms + delivery.timeout.ms; this wait is the send callback.
                    kafka.send(KafkaTopics.POLICY_FLAGGED, event.payload().policyId().toString(), event)
                            .get(sendTimeout.toMillis(), TimeUnit.MILLISECONDS);
                    log.info("published {} eventId={} policyId={}",
                            event.eventType(), event.eventId(), event.payload().policyId());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    logFailure(event, e);
                    logLost(events.subList(i + 1, events.size()), "publisher interrupted");
                    return;
                } catch (Exception e) {
                    logFailure(event, e);
                    logLost(events.subList(i + 1, events.size()), "an earlier send in the batch failed");
                    return;
                }
            }
        });
    }

    /** Logs every event of this batch as lost; used when the executor rejects the whole task. */
    void logAllLost(String why) {
        withCorrelationId(() -> logLost(events, why));
    }

    private static void logFailure(EventEnvelope<PolicyFlaggedPayload> event, Exception e) {
        log.error("publish failed eventId={} policyId={} correlationId={}",
                event.eventId(), event.payload().policyId(), event.correlationId(), e);
    }

    private static void logLost(List<EventEnvelope<PolicyFlaggedPayload>> lost, String why) {
        for (EventEnvelope<PolicyFlaggedPayload> event : lost) {
            log.error("event lost, not sent ({}) eventId={} policyId={} correlationId={}",
                    why, event.eventId(), event.payload().policyId(), event.correlationId());
        }
    }

    /** All events of a batch come from one request, so they share its correlation ID. */
    private void withCorrelationId(Runnable action) {
        String correlationId = events.isEmpty() ? null : events.getFirst().correlationId();
        if (correlationId != null) {
            MDC.put(MDC_KEY, correlationId);
        }
        try {
            action.run();
        } finally {
            MDC.remove(MDC_KEY);
        }
    }
}
