package com.chubb.apac.policy.service;

import com.chubb.apac.policy.domain.model.PolicySummary;
import com.chubb.apac.policy.domain.model.PolicySummary.ExpiringSoon;
import com.chubb.apac.policy.domain.port.PolicyRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Dashboard headline figures, aggregated in the database (D6). Global, not filtered (A10).
 * "Expiring soon" = ACTIVE with expiry between today and today + N days (A1).
 *
 * <p>Cached per {@code expiringWithinDays} (D10): the method body only runs on a cache miss. Writes evict
 * the cache through {@link com.chubb.apac.policy.domain.port.PolicySummaryCacheInvalidator}; the TTL is
 * the safety net. {@code generatedAt} therefore tells the caller how old the figures are.
 */
@Service
@Transactional(readOnly = true)
public class PolicySummaryService {

    /** Cache holding one summary per {@code expiringWithinDays} value. */
    public static final String CACHE_NAME = "policySummary";

    private static final Logger log = LoggerFactory.getLogger(PolicySummaryService.class);

    private final PolicyRepository policies;
    private final Clock clock;

    public PolicySummaryService(PolicyRepository policies, Clock clock) {
        this.policies = policies;
        this.clock = clock;
    }

    @Cacheable(cacheNames = CACHE_NAME, key = "#expiringWithinDays")
    public PolicySummary getSummary(int expiringWithinDays) {
        log.info("summary cache MISS – computing (expiringWithinDays={})", expiringWithinDays);
        Instant now = Instant.now(clock);
        LocalDate today = LocalDate.ofInstant(now, clock.getZone());
        long expiring = policies.countActiveExpiringBetween(today, today.plusDays(expiringWithinDays));
        return new PolicySummary(
                policies.countByStatus(),
                policies.sumPremiumByLineOfBusinessAndCurrency(),
                new ExpiringSoon(expiringWithinDays, expiring),
                policies.countFlagged(),
                now);
    }
}
