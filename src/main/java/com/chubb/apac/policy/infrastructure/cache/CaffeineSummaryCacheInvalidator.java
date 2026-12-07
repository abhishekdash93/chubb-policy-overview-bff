package com.chubb.apac.policy.infrastructure.cache;

import com.chubb.apac.policy.domain.port.PolicySummaryCacheInvalidator;
import com.chubb.apac.policy.service.PolicySummaryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Clears the summary cache <b>after commit</b> when called inside a transaction (a rollback never
 * evicts), or immediately when there is none. Evicting before commit would let a concurrent reader
 * re-cache the old figures until the TTL expires.
 */
@Component
class CaffeineSummaryCacheInvalidator implements PolicySummaryCacheInvalidator {

    private static final Logger log = LoggerFactory.getLogger(CaffeineSummaryCacheInvalidator.class);

    private final CacheManager cacheManager;

    CaffeineSummaryCacheInvalidator(CacheManager cacheManager) {
        this.cacheManager = cacheManager;
    }

    @Override
    public void evictSummaries() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    clear();
                }
            });
        } else {
            clear();
        }
    }

    private void clear() {
        Cache cache = cacheManager.getCache(PolicySummaryService.CACHE_NAME);
        if (cache != null) {
            cache.clear();
            log.info("summary cache evicted");
        }
    }
}
