package com.chubb.apac.policy.infrastructure.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.chubb.apac.policy.AbstractIntegrationTest;
import com.chubb.apac.policy.domain.model.PolicySummary;
import com.chubb.apac.policy.domain.port.PolicyRepository;
import com.chubb.apac.policy.service.PolicyFlaggingService;
import com.chubb.apac.policy.service.PolicySummaryService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * The summary cache in the real Spring context (proxies, transactions, PostgreSQL). The repository is
 * a spy, so "served from the cache" means "the database was not queried again".
 */
class SummaryCacheIT extends AbstractIntegrationTest {

    @MockitoSpyBean
    private PolicyRepository repository;

    @MockitoSpyBean
    private PlatformTransactionManager transactionManager;

    @Autowired
    private PolicySummaryService summaryService;

    @Autowired
    private PolicyFlaggingService flaggingService;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TestRestTemplate rest;

    @AfterEach
    void deleteOwnPolicies() {
        jdbc.update("DELETE FROM policy WHERE policy_number LIKE 'POL-998%'");
    }

    @Test
    void should_serveSecondCallFromCache_when_sameExpiringWindow() {
        PolicySummary first = summaryService.getSummary(30);
        PolicySummary second = summaryService.getSummary(30);

        assertThat(second).isSameAs(first);
        verify(repository, times(1)).countByStatus();
        // The cache advice runs outside the transaction advice: a hit opens no transaction (no pooled connection).
        verify(transactionManager, times(1)).getTransaction(org.mockito.ArgumentMatchers.any());
        verify(repository, times(1)).countActiveExpiringBetween(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    void should_cacheEachExpiringWindowSeparately() {
        PolicySummary days30 = summaryService.getSummary(30);
        PolicySummary days7 = summaryService.getSummary(7);

        assertThat(days7.expiringSoon().withinDays()).isEqualTo(7);
        assertThat(days30.expiringSoon().withinDays()).isEqualTo(30);
        verify(repository, times(2)).countByStatus();
    }

    @Test
    void should_recomputeWithNewFlaggedCount_when_aFlagCommitted() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO policy (id, policy_number, policyholder_name, line_of_business, status, premium_amount,
                    currency, effective_date, expiry_date, region, underwriter, flagged_for_review, created_at, updated_at)
                VALUES (?, 'POL-998001', 'Cache Test Holder', 'MARINE', 'ACTIVE', 2000.00, 'USD',
                    CURRENT_DATE - 5, CURRENT_DATE + 360, 'MALAYSIA', 'Test Underwriter', FALSE,
                    CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)""", id);
        long before = summaryService.getSummary(30).flaggedCount();
        summaryService.getSummary(30); // hit

        flaggingService.flag(List.of(id), null);
        PolicySummary after = summaryService.getSummary(30);

        assertThat(after.flaggedCount()).isEqualTo(before + 1);
        verify(repository, times(2)).countFlagged(); // first miss + recompute after eviction
    }

    @Test
    void should_keepCache_when_flagChangesNothing() {
        UUID alreadyFlagged = jdbc.queryForObject(
                "SELECT id FROM policy WHERE flagged_for_review ORDER BY policy_number LIMIT 1", UUID.class);
        summaryService.getSummary(30);

        flaggingService.flag(List.of(alreadyFlagged, UUID.randomUUID()), null);
        summaryService.getSummary(30);

        verify(repository, times(1)).countFlagged();
    }

    @Test
    void should_exposeCacheAndHitMetric_onActuator() {
        rest.getForEntity("/api/v1/policies/summary", String.class);
        rest.getForEntity("/api/v1/policies/summary", String.class);

        String caches = rest.getForObject("/actuator/caches", String.class);
        String hits = rest.getForObject(
                "/actuator/metrics/cache.gets?tag=cache:policySummary&tag=result:hit", String.class);

        assertThat(caches).contains("\"policySummary\"");
        assertThat(hits).contains("\"name\":\"cache.gets\"").doesNotContain("\"value\":0.0");
    }
}
