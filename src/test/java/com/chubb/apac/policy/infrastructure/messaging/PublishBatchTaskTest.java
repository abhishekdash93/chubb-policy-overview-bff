package com.chubb.apac.policy.infrastructure.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.common.errors.TimeoutException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.support.SendResult;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@ExtendWith(OutputCaptureExtension.class)
class PublishBatchTaskTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(1);

    @SuppressWarnings("unchecked")
    private final KafkaOperations<String, Object> kafka = mock(KafkaOperations.class);

    private final EventEnvelope<PolicyFlaggedPayload> first = event("POL-000001");
    private final EventEnvelope<PolicyFlaggedPayload> second = event("POL-000002");
    private final EventEnvelope<PolicyFlaggedPayload> third = event("POL-000003");

    @Test
    void should_sendEveryEvent_inOrder_keyedByPolicyId(CapturedOutput output) {
        givenSendSucceeds(first);
        givenSendSucceeds(second);

        new PublishBatchTask(kafka, List.of(first, second), TIMEOUT).run();

        verify(kafka).send(KafkaTopics.POLICY_FLAGGED, key(first), first);
        verify(kafka).send(KafkaTopics.POLICY_FLAGGED, key(second), second);
        assertThat(output.getOut())
                .contains("published PolicyFlaggedForReview eventId=" + first.eventId() + " policyId=" + key(first))
                .contains("published PolicyFlaggedForReview eventId=" + second.eventId());
    }

    @Test
    void should_stopAtFirstFailure_andLogTheRestAsLost(CapturedOutput output) {
        givenSendSucceeds(first);
        when(kafka.send(KafkaTopics.POLICY_FLAGGED, key(second), second))
                .thenReturn(CompletableFuture.failedFuture(new TimeoutException("broker down")));

        new PublishBatchTask(kafka, List.of(first, second, third), TIMEOUT).run();

        verify(kafka, never()).send(eq(KafkaTopics.POLICY_FLAGGED), eq(key(third)), any());
        assertThat(output.getOut())
                .contains("publish failed eventId=" + second.eventId() + " policyId=" + key(second)
                        + " correlationId=corr-1")
                .contains("event lost, not sent (an earlier send in the batch failed) eventId=" + third.eventId());
    }

    @Test
    void should_neverThrow_when_sendThrowsSynchronously(CapturedOutput output) {
        when(kafka.send(KafkaTopics.POLICY_FLAGGED, key(first), first)).thenThrow(new IllegalStateException("closed"));

        new PublishBatchTask(kafka, List.of(first, second), TIMEOUT).run();

        assertThat(output.getOut()).contains("publish failed eventId=" + first.eventId())
                .contains("event lost, not sent (an earlier send in the batch failed) eventId=" + second.eventId());
    }

    @Test
    void should_logEveryEventAsLost_when_publisherQueueIsFull(CapturedOutput output) throws Exception {
        MessagingProperties properties = new MessagingProperties(true,
                new MessagingProperties.Retry(3, Duration.ofMillis(500), 2.0),
                new MessagingProperties.Publisher(1, 1));
        ThreadPoolTaskExecutor executor = new MessagingConfig().kafkaPublisher(properties);
        executor.initialize();
        CountDownLatch busy = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            executor.execute(() -> {
                busy.countDown();
                awaitQuietly(release);
            });
            assertThat(busy.await(5, TimeUnit.SECONDS)).isTrue();
            executor.execute(() -> { }); // fills the queue (capacity 1)

            executor.execute(new PublishBatchTask(kafka, List.of(first, second), TIMEOUT));

            assertThat(output.getOut())
                    .contains("event lost, not sent (publisher queue full) eventId=" + first.eventId())
                    .contains("event lost, not sent (publisher queue full) eventId=" + second.eventId());
        } finally {
            release.countDown();
            executor.shutdown();
        }
    }

    private void givenSendSucceeds(EventEnvelope<PolicyFlaggedPayload> event) {
        when(kafka.send(KafkaTopics.POLICY_FLAGGED, key(event), event))
                .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));
    }

    private static String key(EventEnvelope<PolicyFlaggedPayload> event) {
        return event.payload().policyId().toString();
    }

    private static EventEnvelope<PolicyFlaggedPayload> event(String policyNumber) {
        return new EventEnvelope<>(UUID.randomUUID(), PolicyFlaggedPayload.EVENT_TYPE, 1,
                Instant.parse("2026-12-05T10:00:00Z"), "corr-1",
                new PolicyFlaggedPayload(UUID.randomUUID(), policyNumber, "reason"));
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
