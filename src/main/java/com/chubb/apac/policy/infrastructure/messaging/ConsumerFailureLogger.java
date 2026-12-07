package com.chubb.apac.policy.infrastructure.messaging;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.listener.RetryListener;

/**
 * Logs what the consumer error handler does with a failed record, which Spring Kafka itself keeps quiet
 * about: each failed attempt (WARN), the hand-off to the DLT (WARN) and a failed DLT publish (ERROR).
 * Only coordinates, the key ({@code policyId}) and the reason are logged, never the payload.
 *
 * <p>Non-retryable failures also pass through here: they get one failed attempt and are then
 * dead-lettered at once, so every dead-lettered record has at least one "failed" line before it.
 */
class ConsumerFailureLogger implements RetryListener {

    private static final Logger log = LoggerFactory.getLogger(ConsumerFailureLogger.class);

    @Override
    public void failedDelivery(ConsumerRecord<?, ?> record, Exception ex, int deliveryAttempt) {
        withCorrelationId(record, () -> log.warn(
                "event processing failed topic={} partition={} offset={} key={} attempt={} reason={}",
                record.topic(), record.partition(), record.offset(), record.key(), deliveryAttempt,
                MessagingConfig.reason(ex)));
    }

    @Override
    public void recovered(ConsumerRecord<?, ?> record, Exception ex) {
        withCorrelationId(record, () -> log.warn(
                "event dead-lettered topic={} partition={} offset={} key={} dlt={} reason={}",
                record.topic(), record.partition(), record.offset(), record.key(),
                MessagingConfig.deadLetterTopic(record.topic()), MessagingConfig.reason(ex)));
    }

    @Override
    public void recoveryFailed(ConsumerRecord<?, ?> record, Exception original, Exception failure) {
        withCorrelationId(record, () -> log.error(
                "dead-letter publish failed, record will be redelivered topic={} partition={} offset={} key={} reason={} dltError={}",
                record.topic(), record.partition(), record.offset(), record.key(),
                MessagingConfig.reason(original), failure.getClass().getSimpleName()));
    }

    /** The listener has already cleared the MDC; restore the event's correlation ID when it could be read. */
    private static void withCorrelationId(ConsumerRecord<?, ?> record, Runnable logStatement) {
        String correlationId = record.value() instanceof EventEnvelope<?> event ? event.correlationId() : null;
        if (correlationId == null) {
            logStatement.run();
            return;
        }
        MDC.put(PublishBatchTask.MDC_KEY, correlationId);
        try {
            logStatement.run();
        } finally {
            MDC.remove(PublishBatchTask.MDC_KEY);
        }
    }
}
