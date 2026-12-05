package com.chubb.apac.policy.infrastructure.cache;

import static org.assertj.core.api.Assertions.assertThat;

import com.chubb.apac.policy.service.PolicySummaryService;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

class CaffeineSummaryCacheInvalidatorTest {

    private final CacheManager cacheManager =
            new CacheConfig().cacheManager(new SummaryCacheProperties(Duration.ofSeconds(60), 365));
    private final Cache cache = cacheManager.getCache(PolicySummaryService.CACHE_NAME);
    private final CaffeineSummaryCacheInvalidator invalidator = new CaffeineSummaryCacheInvalidator(cacheManager);

    @AfterEach
    void clearTransactionState() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void should_evictOnlyAfterCommit_when_calledInsideATransaction() {
        cache.put(30, "summary");
        TransactionSynchronizationManager.initSynchronization();

        invalidator.evictSummaries();

        assertThat(cache.get(30)).as("still cached before commit").isNotNull();
        TransactionSynchronizationUtils.triggerAfterCommit();
        assertThat(cache.get(30)).as("evicted after commit").isNull();
    }

    @Test
    void should_notEvict_when_transactionRollsBack() {
        cache.put(30, "summary");
        TransactionSynchronizationManager.initSynchronization();

        invalidator.evictSummaries();
        TransactionSynchronizationUtils.triggerAfterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);

        assertThat(cache.get(30)).isNotNull();
    }

    @Test
    void should_evictImmediately_when_noTransactionIsActive() {
        cache.put(7, "summary");
        cache.put(30, "summary");

        invalidator.evictSummaries();

        assertThat(cache.get(7)).isNull();
        assertThat(cache.get(30)).isNull();
    }

    @Test
    void should_knowOnlyTheSummaryCache_soTyposFailLoudly() {
        assertThat(cacheManager.getCacheNames()).containsExactly(PolicySummaryService.CACHE_NAME);
        assertThat(cacheManager.getCache("policySumary")).isNull();
    }
}
