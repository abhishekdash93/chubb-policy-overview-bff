package com.chubb.apac.policy.infrastructure.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.chubb.apac.policy.domain.exception.InvalidStatusTransitionException;
import com.chubb.apac.policy.domain.model.PolicyStatus;
import java.time.Instant;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.errors.TimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.listener.ListenerExecutionFailedException;

class ConsumerFailureLoggerTest {

    private static final UUID POLICY = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final Exception INVALID_TRANSITION = new ListenerExecutionFailedException("Listener failed",
            new InvalidStatusTransitionException(POLICY, "CANCELLED", "ACTIVE"));

    private final ConsumerFailureLogger logger = new ConsumerFailureLogger();
    private final Logger logback = (Logger) LoggerFactory.getLogger(ConsumerFailureLogger.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    @BeforeEach
    void captureLogs() {
        logs.start();
        logback.addAppender(logs);
    }

    @AfterEach
    void releaseLogs() {
        logback.detachAppender(logs);
    }

    @Test
    void should_logEachFailedAttempt_withCoordinatesAndRootCause() {
        logger.failedDelivery(record(null), INVALID_TRANSITION, 2);

        ILoggingEvent event = onlyEvent();
        assertThat(event.getLevel()).isEqualTo(Level.WARN);
        assertThat(event.getFormattedMessage()).isEqualTo(
                "event processing failed topic=policy.status-changed.v1 partition=1 offset=42 key=" + POLICY
                        + " attempt=2 reason=InvalidStatusTransitionException: Policy " + POLICY
                        + " cannot move from CANCELLED to ACTIVE.");
        assertThat(event.getMDCPropertyMap()).doesNotContainKey(PublishBatchTask.MDC_KEY); // value unreadable
    }

    @Test
    void should_logDeadLetter_withTargetTopicAndCorrelationId() {
        logger.recovered(record(envelope("corr-dlt-1")), INVALID_TRANSITION);

        ILoggingEvent event = onlyEvent();
        assertThat(event.getLevel()).isEqualTo(Level.WARN);
        assertThat(event.getFormattedMessage()).startsWith(
                "event dead-lettered topic=policy.status-changed.v1 partition=1 offset=42 key=" + POLICY
                        + " dlt=policy.status-changed.v1.DLT reason=InvalidStatusTransitionException");
        assertThat(event.getMDCPropertyMap()).containsEntry(PublishBatchTask.MDC_KEY, "corr-dlt-1");
        assertThat(MDC.get(PublishBatchTask.MDC_KEY)).isNull(); // not leaked to the next record
    }

    @Test
    void should_logError_when_deadLetterPublishFails() {
        logger.recoveryFailed(record(null), INVALID_TRANSITION, new TimeoutException("broker down"));

        ILoggingEvent event = onlyEvent();
        assertThat(event.getLevel()).isEqualTo(Level.ERROR);
        assertThat(event.getFormattedMessage())
                .startsWith("dead-letter publish failed, record will be redelivered topic=policy.status-changed.v1")
                .endsWith("dltError=TimeoutException");
    }

    @Test
    void should_neverLogThePayload() {
        logger.recovered(record(envelope("corr-2")), INVALID_TRANSITION);

        assertThat(onlyEvent().getFormattedMessage()).doesNotContain("eventType").doesNotContain("newStatus");
    }

    private ILoggingEvent onlyEvent() {
        assertThat(logs.list).hasSize(1);
        return logs.list.getFirst();
    }

    private static EventEnvelope<PolicyStatusChangedPayload> envelope(String correlationId) {
        return new EventEnvelope<>(UUID.randomUUID(), "PolicyStatusChanged", 1, Instant.parse("2026-12-05T10:00:00Z"),
                correlationId, new PolicyStatusChangedPayload(POLICY, PolicyStatus.ACTIVE));
    }

    private static ConsumerRecord<String, Object> record(Object value) {
        return new ConsumerRecord<>(KafkaTopics.POLICY_STATUS_CHANGED, 1, 42L, POLICY.toString(), value);
    }
}
