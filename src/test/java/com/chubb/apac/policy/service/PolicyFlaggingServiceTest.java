package com.chubb.apac.policy.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.chubb.apac.policy.domain.exception.DuplicatePolicyIdsException;
import com.chubb.apac.policy.domain.model.FlagResult;
import com.chubb.apac.policy.domain.model.PolicyFlaggedEvent;
import com.chubb.apac.policy.domain.port.PolicyEventPublisher;
import com.chubb.apac.policy.domain.port.PolicyRepository;
import com.chubb.apac.policy.domain.port.PolicySummaryCacheInvalidator;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PolicyFlaggingServiceTest {

    private static final Instant NOW = Instant.parse("2026-03-15T10:00:00Z");

    private static final UUID NEW_1 = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID ALREADY = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID UNKNOWN = UUID.fromString("00000000-0000-4000-8000-000000000003");
    private static final UUID NEW_2 = UUID.fromString("00000000-0000-4000-8000-000000000004");

    @Mock
    private PolicyRepository policies;

    @Mock
    private PolicySummaryCacheInvalidator summaryCache;

    @Mock
    private PolicyEventPublisher events;

    private PolicyFlaggingService service;

    @BeforeEach
    void setUp() {
        service = new PolicyFlaggingService(policies, summaryCache, events, Clock.fixed(NOW, ZoneOffset.UTC));
        // Every newly flagged policy exists, so it has a number; tests about events stub exact values.
        lenient().when(policies.findPolicyNumbers(anyCollection())).thenAnswer(invocation -> {
            Collection<UUID> ids = invocation.getArgument(0);
            return ids.stream().collect(Collectors.toMap(id -> id, id -> "POL-" + id.toString().substring(30)));
        });
    }

    @Test
    void should_classifyEveryId_inRequestOrder_when_mixedRequest() {
        List<UUID> request = List.of(UNKNOWN, NEW_1, ALREADY, NEW_2);
        when(policies.flagIfNotFlagged(request, NOW)).thenReturn(Set.of(NEW_1, NEW_2));
        when(policies.findExistingIds(List.of(UNKNOWN, ALREADY))).thenReturn(Set.of(ALREADY));

        FlagResult result = service.flag(request, null);

        assertThat(result.flaggedIds()).containsExactly(NEW_1, NEW_2);
        assertThat(result.alreadyFlaggedIds()).containsExactly(ALREADY);
        assertThat(result.notFoundIds()).containsExactly(UNKNOWN);
    }

    @Test
    void should_returnAllInNotFound_when_noIdExists() {
        List<UUID> request = List.of(UNKNOWN, NEW_1);
        when(policies.flagIfNotFlagged(request, NOW)).thenReturn(Set.of());
        when(policies.findExistingIds(request)).thenReturn(Set.of());

        FlagResult result = service.flag(request, null);

        assertThat(result.flaggedIds()).isEmpty();
        assertThat(result.alreadyFlaggedIds()).isEmpty();
        assertThat(result.notFoundIds()).containsExactly(UNKNOWN, NEW_1);
    }

    @Test
    void should_notLookUpExistence_when_everyIdWasNewlyFlagged() {
        List<UUID> request = List.of(NEW_1, NEW_2);
        when(policies.flagIfNotFlagged(request, NOW)).thenReturn(Set.of(NEW_1, NEW_2));

        FlagResult result = service.flag(request, null);

        assertThat(result.flaggedIds()).containsExactly(NEW_1, NEW_2);
        verify(policies, never()).findExistingIds(any());
    }

    @Test
    void should_rejectWithoutTouchingTheDatabase_when_idsAreDuplicated() {
        List<UUID> request = List.of(NEW_1, ALREADY, NEW_1, ALREADY, UNKNOWN);

        assertThatThrownBy(() -> service.flag(request, null))
                .isInstanceOfSatisfying(DuplicatePolicyIdsException.class,
                        e -> assertThat(e.getDuplicates()).containsExactlyInAnyOrder(NEW_1, ALREADY));
        verifyNoInteractions(policies, summaryCache, events);
    }

    @Test
    void should_evictSummaryCache_when_anyPolicyWasNewlyFlagged() {
        List<UUID> request = List.of(NEW_1, ALREADY);
        when(policies.flagIfNotFlagged(request, NOW)).thenReturn(Set.of(NEW_1));
        when(policies.findExistingIds(List.of(ALREADY))).thenReturn(Set.of(ALREADY));

        service.flag(request, null);

        verify(summaryCache).evictSummaries();
    }

    @Test
    void should_keepSummaryCache_when_nothingWasNewlyFlagged() {
        List<UUID> request = List.of(ALREADY, UNKNOWN);
        when(policies.flagIfNotFlagged(request, NOW)).thenReturn(Set.of());
        when(policies.findExistingIds(request)).thenReturn(Set.of(ALREADY));

        service.flag(request, null);

        verifyNoInteractions(summaryCache);
    }

    @Test
    void should_publishOneEventPerNewlyFlaggedPolicy_inRequestOrder_withReason() {
        List<UUID> request = List.of(NEW_2, ALREADY, UNKNOWN, NEW_1);
        when(policies.flagIfNotFlagged(request, NOW)).thenReturn(Set.of(NEW_1, NEW_2));
        when(policies.findExistingIds(List.of(ALREADY, UNKNOWN))).thenReturn(Set.of(ALREADY));
        when(policies.findPolicyNumbers(List.of(NEW_2, NEW_1)))
                .thenReturn(Map.of(NEW_1, "POL-000001", NEW_2, "POL-000004"));

        service.flag(request, "Premium looks high");

        verify(events).publishFlagged(List.of(
                new PolicyFlaggedEvent(NEW_2, "POL-000004", "Premium looks high"),
                new PolicyFlaggedEvent(NEW_1, "POL-000001", "Premium looks high")));
    }

    @Test
    void should_publishNothing_when_nothingWasNewlyFlagged() {
        List<UUID> request = List.of(ALREADY, UNKNOWN);
        when(policies.flagIfNotFlagged(request, NOW)).thenReturn(Set.of());
        when(policies.findExistingIds(request)).thenReturn(Set.of(ALREADY));

        service.flag(request, "ignored");

        verifyNoInteractions(events);
    }
}
