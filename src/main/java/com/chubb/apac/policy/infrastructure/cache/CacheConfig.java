package com.chubb.apac.policy.infrastructure.cache;

import com.chubb.apac.policy.service.PolicySummaryService;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.util.List;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/**
 * Caffeine-backed Spring Cache (D10). Only the summary is cached; list pages are not (NOTES.md).
 *
 * <p>The caching advice is ordered just outside the transaction advice, so a cache hit returns
 * before a transaction (and a pooled connection) is opened.
 */
@Configuration(proxyBeanMethods = false)
@EnableCaching(order = Ordered.LOWEST_PRECEDENCE - 1)
@EnableConfigurationProperties(SummaryCacheProperties.class)
public class CacheConfig {

    @Bean
    CacheManager cacheManager(SummaryCacheProperties properties) {
        CaffeineCacheManager manager = new CaffeineCacheManager();
        manager.setCacheNames(List.of()); // no caches created on the fly: a typo in a cache name fails loudly
        manager.setAllowNullValues(false);
        manager.registerCustomCache(PolicySummaryService.CACHE_NAME, Caffeine.newBuilder()
                .expireAfterWrite(properties.summaryTtl())
                .maximumSize(properties.summaryMaxSize())
                .recordStats() // feeds cache.gets{result=hit|miss} in /actuator/metrics
                .build());
        return manager;
    }
}
