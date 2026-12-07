package com.chubb.apac.policy.infrastructure.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.chubb.apac.policy.domain.exception.DuplicateEventException;
import com.chubb.apac.policy.domain.exception.InvalidStatusTransitionException;
import com.chubb.apac.policy.domain.model.PolicyStatus;
import com.chubb.apac.policy.domain.model.StatusChangeOutcome;
import com.chubb.apac.policy.service.PolicyStatusChangeService;
import java.time.Instant;
import java.util.UUID;
import java.util.stream.Stream;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.kafka.listener.ListenerExecutionFailedException;

@ExtendWith(OutputCaptureExtension.class)
class PolicyStatusChangedListenerTest {

    private static final UUID EVENT = UUID.fromString("00000000-0000-4000-8000-0000000000e1");
    private static final UUID POLICY = UUID.fromString("00000000-0000-4000-8000-000000000001");

    private final PolicyStatusChangeService service = mock(PolicyStatusChangeService.class);
    private final PolicyStatusChangedListener listener = new PolicyStatusChangedListener(service);

    @Test
    void should_acknowledgeAndLogDuplicate_when_anotherConsumerWonTheRace(CapturedOutput output) {
        when(service.apply(EVENT, POLICY, PolicyStatus.CANCELLED)).thenThrow(new DuplicateEventException(EVENT, null));

        assertThatCode(() -> listener.onStatusChanged(record(valid()))).doesNotThrowAnyException();
        assertThat(output.getOut()).contains("duplicate event skipped eventId=" + EVENT);
    }

    @Test
    void should_logReceiptAndOutcome_when_statusApplied(CapturedOutput output) {
        when(service.apply(EVENT, POLICY, PolicyStatus.CANCELLED)).thenReturn(StatusChangeOutcome.APPLIED);

        listener.onStatusChanged(record(valid()));

        assertThat(output.getOut())
                .contains("status change event received eventId=" + EVENT + " policyId=" + POLICY
                        + " newStatus=CANCELLED partition=0 offset=0 occurredAt=2026-12-05T10:00:00Z")
                .contains("status change applied eventId=" + EVENT + " policyId=" + POLICY + " newStatus=CANCELLED durationMs=");
    }

    @Test
    void should_logNoOp_when_statusUnchanged(CapturedOutput output) {
        when(service.apply(EVENT, POLICY, PolicyStatus.CANCELLED)).thenReturn(StatusChangeOutcome.NO_OP);

        listener.onStatusChanged(record(valid()));

        assertThat(output.getOut()).contains("status unchanged, event recorded eventId=" + EVENT);
    }

    @Test
    void should_logDuplicate_when_eventAlreadyProcessed(CapturedOutput output) {
        when(service.apply(EVENT, POLICY, PolicyStatus.CANCELLED)).thenReturn(StatusChangeOutcome.DUPLICATE);

        listener.onStatusChanged(record(valid()));

        assertThat(output.getOut()).contains("duplicate event skipped eventId=" + EVENT);
    }

    @Test
    void should_propagate_when_transitionNotAllowed_soTheErrorHandlerDeadLettersIt() {
        when(service.apply(EVENT, POLICY, PolicyStatus.CANCELLED))
                .thenThrow(new InvalidStatusTransitionException(POLICY, "EXPIRED", "CANCELLED"));

        assertThatThrownBy(() -> listener.onStatusChanged(record(valid())))
                .isInstanceOf(InvalidStatusTransitionException.class);
    }

    @ParameterizedTest
    @MethodSource("invalidEvents")
    void should_rejectWithoutCallingTheService_when_envelopeInvalid(EventEnvelope<PolicyStatusChangedPayload> event) {
        assertThatThrownBy(() -> listener.onStatusChanged(record(event))).isInstanceOf(InvalidEventException.class);
        verifyNoInteractions(service);
    }

    static Stream<EventEnvelope<PolicyStatusChangedPayload>> invalidEvents() {
        PolicyStatusChangedPayload payload = new PolicyStatusChangedPayload(POLICY, PolicyStatus.CANCELLED);
        Instant at = Instant.parse("2026-12-05T10:00:00Z");
        return Stream.of(
                null,
                new EventEnvelope<>(null, "PolicyStatusChanged", 1, at, "c", payload),
                new EventEnvelope<>(EVENT, "PolicyFlaggedForReview", 1, at, "c", payload),
                new EventEnvelope<>(EVENT, "PolicyStatusChanged", 2, at, "c", payload),
                new EventEnvelope<>(EVENT, "PolicyStatusChanged", 1, at, "c", null),
                new EventEnvelope<>(EVENT, "PolicyStatusChanged", 1, at, "c", new PolicyStatusChangedPayload(null, PolicyStatus.ACTIVE)),
                new EventEnvelope<>(EVENT, "PolicyStatusChanged", 1, at, "c", new PolicyStatusChangedPayload(POLICY, null)));
    }

    @Test
    void should_reportRootCause_asDeadLetterReason() {
        var wrapped = new ListenerExecutionFailedException("Listener failed",
                new InvalidStatusTransitionException(POLICY, "CANCELLED", "ACTIVE"));

        assertThat(MessagingConfig.reason(wrapped))
                .isEqualTo("InvalidStatusTransitionException: Policy " + POLICY + " cannot move from CANCELLED to ACTIVE.");
    }

    private static EventEnvelope<PolicyStatusChangedPayload> valid() {
        return new EventEnvelope<>(EVENT, "PolicyStatusChanged", 1, Instant.parse("2026-12-05T10:00:00Z"), "corr-1",
                new PolicyStatusChangedPayload(POLICY, PolicyStatus.CANCELLED));
    }

    private static ConsumerRecord<String, EventEnvelope<PolicyStatusChangedPayload>> record(
            EventEnvelope<PolicyStatusChangedPayload> event) {
        return new ConsumerRecord<>(KafkaTopics.POLICY_STATUS_CHANGED, 0, 0L, POLICY.toString(), event);
    }
}
