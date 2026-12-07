package com.chubb.apac.policy.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.chubb.apac.policy.domain.exception.DuplicateEventException;
import com.chubb.apac.policy.domain.exception.InvalidStatusTransitionException;
import com.chubb.apac.policy.domain.exception.PolicyNotFoundException;
import com.chubb.apac.policy.domain.model.Policy;
import com.chubb.apac.policy.domain.model.PolicyStatus;
import com.chubb.apac.policy.domain.model.StatusChangeOutcome;
import com.chubb.apac.policy.domain.port.PolicyRepository;
import com.chubb.apac.policy.domain.port.PolicySummaryCacheInvalidator;
import com.chubb.apac.policy.domain.port.ProcessedEventRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PolicyStatusChangeServiceTest {

    private static final Instant NOW = Instant.parse("2026-03-15T10:00:00Z");
    private static final UUID EVENT = UUID.fromString("00000000-0000-4000-8000-0000000000e1");
    private static final UUID POLICY = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @Mock
    private PolicyRepository policies;

    @Mock
    private ProcessedEventRepository processedEvents;

    @Mock
    private PolicySummaryCacheInvalidator summaryCache;

    private PolicyStatusChangeService service;

    @BeforeEach
    void setUp() {
        service = new PolicyStatusChangeService(policies, processedEvents, summaryCache, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @ParameterizedTest
    @CsvSource({"PENDING,ACTIVE", "PENDING,CANCELLED", "ACTIVE,EXPIRED", "ACTIVE,CANCELLED"})
    void should_recordFirst_thenApply_andEvict_when_transitionAllowed(PolicyStatus from, PolicyStatus to) {
        givenPolicyIn(from);

        assertThat(service.apply(EVENT, POLICY, to)).isEqualTo(StatusChangeOutcome.APPLIED);

        InOrder order = inOrder(processedEvents, policies, summaryCache);
        order.verify(processedEvents).record(EVENT, NOW);
        order.verify(policies).changeStatus(POLICY, to, NOW);
        order.verify(summaryCache).evictSummaries();
    }

    @Test
    void should_skipWithoutRecordingOrReading_when_eventAlreadyProcessed() {
        when(processedEvents.exists(EVENT)).thenReturn(true);

        assertThat(service.apply(EVENT, POLICY, PolicyStatus.ACTIVE)).isEqualTo(StatusChangeOutcome.DUPLICATE);

        verify(processedEvents, never()).record(any(), any());
        verifyNoInteractions(policies, summaryCache);
    }

    @Test
    void should_recordButChangeNothing_when_statusIsAlreadyTheTarget() {
        givenPolicyIn(PolicyStatus.ACTIVE);

        assertThat(service.apply(EVENT, POLICY, PolicyStatus.ACTIVE)).isEqualTo(StatusChangeOutcome.NO_OP);

        verify(processedEvents).record(EVENT, NOW);
        verify(policies, never()).changeStatus(any(), any(), any());
        verifyNoInteractions(summaryCache);
    }

    @ParameterizedTest
    @CsvSource({"CANCELLED,ACTIVE", "EXPIRED,ACTIVE", "ACTIVE,PENDING", "EXPIRED,CANCELLED"})
    void should_reject_when_transitionNotAllowed(PolicyStatus from, PolicyStatus to) {
        givenPolicyIn(from);

        assertThatThrownBy(() -> service.apply(EVENT, POLICY, to))
                .isInstanceOfSatisfying(InvalidStatusTransitionException.class, e -> {
                    assertThat(e.getFrom()).isEqualTo(from.name());
                    assertThat(e.getTo()).isEqualTo(to.name());
                });
        verify(policies, never()).changeStatus(any(), any(), any());
        verifyNoInteractions(summaryCache);
    }

    @Test
    void should_reject_when_policyUnknown() {
        when(policies.findById(POLICY)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.apply(EVENT, POLICY, PolicyStatus.ACTIVE))
                .isInstanceOf(PolicyNotFoundException.class);
        verifyNoInteractions(summaryCache);
    }

    @Test
    void should_stopBeforeReadingThePolicy_when_anotherConsumerRecordedTheEventFirst() {
        doThrow(new DuplicateEventException(EVENT, null)).when(processedEvents).record(EVENT, NOW);

        assertThatThrownBy(() -> service.apply(EVENT, POLICY, PolicyStatus.ACTIVE))
                .isInstanceOf(DuplicateEventException.class);
        verifyNoInteractions(policies, summaryCache);
    }

    private void givenPolicyIn(PolicyStatus status) {
        Policy base = PolicyFixtures.policy(POLICY);
        Policy policy = new Policy(base.id(), base.policyNumber(), base.policyholderName(), base.lineOfBusiness(),
                status, base.premiumAmount(), base.currency(), base.effectiveDate(), base.expiryDate(),
                base.region(), base.underwriter(), base.flaggedForReview(), base.createdAt(), base.updatedAt());
        when(policies.findById(POLICY)).thenReturn(Optional.of(policy));
    }
}
