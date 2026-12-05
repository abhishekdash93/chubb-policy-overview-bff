package com.chubb.apac.policy.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.chubb.apac.policy.domain.model.Currency;
import com.chubb.apac.policy.domain.model.LineOfBusiness;
import com.chubb.apac.policy.domain.model.PolicyStatus;
import com.chubb.apac.policy.domain.model.PolicySummary;
import com.chubb.apac.policy.domain.model.PolicySummary.PremiumTotal;
import com.chubb.apac.policy.domain.port.PolicyRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PolicySummaryServiceTest {

    private static final Instant NOW = Instant.parse("2026-03-15T23:30:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 3, 15);

    @Mock
    private PolicyRepository policies;

    private PolicySummaryService service;

    @BeforeEach
    void setUp() {
        service = new PolicySummaryService(policies, Clock.fixed(NOW, ZoneOffset.UTC));
        when(policies.countByStatus()).thenReturn(Map.of(PolicyStatus.ACTIVE, 136L, PolicyStatus.PENDING, 25L));
        when(policies.sumPremiumByLineOfBusinessAndCurrency()).thenReturn(List.of(
                new PremiumTotal(LineOfBusiness.MARINE, Currency.USD, new BigDecimal("1000.00"))));
        when(policies.countFlagged()).thenReturn(12L);
    }

    @Test
    void should_includeEveryStatus_withZeroForMissingOnes() {
        when(policies.countActiveExpiringBetween(TODAY, TODAY.plusDays(30))).thenReturn(0L);

        PolicySummary summary = service.getSummary(30);

        assertThat(summary.countsByStatus()).containsExactlyInAnyOrderEntriesOf(Map.of(
                PolicyStatus.ACTIVE, 136L, PolicyStatus.EXPIRED, 0L,
                PolicyStatus.PENDING, 25L, PolicyStatus.CANCELLED, 0L));
    }

    @Test
    void should_countExpiringBetweenTodayAndTodayPlusN_fromTheClock() {
        when(policies.countActiveExpiringBetween(TODAY, TODAY.plusDays(7))).thenReturn(4L);

        PolicySummary summary = service.getSummary(7);

        assertThat(summary.expiringSoon()).isEqualTo(new PolicySummary.ExpiringSoon(7, 4));
    }

    @Test
    void should_passThroughTotalsAndFlaggedCount_and_stampGeneratedAt() {
        when(policies.countActiveExpiringBetween(TODAY, TODAY.plusDays(30))).thenReturn(21L);

        PolicySummary summary = service.getSummary(30);

        assertThat(summary.premiumByLineOfBusiness())
                .containsExactly(new PremiumTotal(LineOfBusiness.MARINE, Currency.USD, new BigDecimal("1000.00")));
        assertThat(summary.flaggedCount()).isEqualTo(12);
        assertThat(summary.generatedAt()).isEqualTo(NOW);
    }
}
