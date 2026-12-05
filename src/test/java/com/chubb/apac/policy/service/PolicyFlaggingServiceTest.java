package com.chubb.apac.policy.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.chubb.apac.policy.domain.exception.DuplicatePolicyIdsException;
import com.chubb.apac.policy.domain.model.FlagResult;
import com.chubb.apac.policy.domain.port.PolicyRepository;
import com.chubb.apac.policy.domain.port.PolicySummaryCacheInvalidator;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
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

    private PolicyFlaggingService service;

    @BeforeEach
    void setUp() {
        service = new PolicyFlaggingService(policies, summaryCache, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void should_classifyEveryId_inRequestOrder_when_mixedRequest() {
        List<UUID> request = List.of(UNKNOWN, NEW_1, ALREADY, NEW_2);
        when(policies.flagIfNotFlagged(request, NOW)).thenReturn(Set.of(NEW_1, NEW_2));
        when(policies.findExistingIds(List.of(UNKNOWN, ALREADY))).thenReturn(Set.of(ALREADY));

        FlagResult result = service.flag(request);

        assertThat(result.flaggedIds()).containsExactly(NEW_1, NEW_2);
        assertThat(result.alreadyFlaggedIds()).containsExactly(ALREADY);
        assertThat(result.notFoundIds()).containsExactly(UNKNOWN);
    }

    @Test
    void should_returnAllInNotFound_when_noIdExists() {
        List<UUID> request = List.of(UNKNOWN, NEW_1);
        when(policies.flagIfNotFlagged(request, NOW)).thenReturn(Set.of());
        when(policies.findExistingIds(request)).thenReturn(Set.of());

        FlagResult result = service.flag(request);

        assertThat(result.flaggedIds()).isEmpty();
        assertThat(result.alreadyFlaggedIds()).isEmpty();
        assertThat(result.notFoundIds()).containsExactly(UNKNOWN, NEW_1);
    }

    @Test
    void should_notLookUpExistence_when_everyIdWasNewlyFlagged() {
        List<UUID> request = List.of(NEW_1, NEW_2);
        when(policies.flagIfNotFlagged(request, NOW)).thenReturn(Set.of(NEW_1, NEW_2));

        FlagResult result = service.flag(request);

        assertThat(result.flaggedIds()).containsExactly(NEW_1, NEW_2);
        verify(policies, never()).findExistingIds(any());
    }

    @Test
    void should_rejectWithoutTouchingTheDatabase_when_idsAreDuplicated() {
        List<UUID> request = List.of(NEW_1, ALREADY, NEW_1, ALREADY, UNKNOWN);

        assertThatThrownBy(() -> service.flag(request))
                .isInstanceOfSatisfying(DuplicatePolicyIdsException.class,
                        e -> assertThat(e.getDuplicates()).containsExactlyInAnyOrder(NEW_1, ALREADY));
        verifyNoInteractions(policies, summaryCache);
    }

    @Test
    void should_evictSummaryCache_when_anyPolicyWasNewlyFlagged() {
        List<UUID> request = List.of(NEW_1, ALREADY);
        when(policies.flagIfNotFlagged(request, NOW)).thenReturn(Set.of(NEW_1));
        when(policies.findExistingIds(List.of(ALREADY))).thenReturn(Set.of(ALREADY));

        service.flag(request);

        verify(summaryCache).evictSummaries();
    }

    @Test
    void should_keepSummaryCache_when_nothingWasNewlyFlagged() {
        List<UUID> request = List.of(ALREADY, UNKNOWN);
        when(policies.flagIfNotFlagged(request, NOW)).thenReturn(Set.of());
        when(policies.findExistingIds(request)).thenReturn(Set.of(ALREADY));

        service.flag(request);

        verifyNoInteractions(summaryCache);
    }
}
