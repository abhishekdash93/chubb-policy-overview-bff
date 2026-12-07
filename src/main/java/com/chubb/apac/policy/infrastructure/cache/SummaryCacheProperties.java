package com.chubb.apac.policy.infrastructure.cache;

import java.time.Duration;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code app.cache.*}: summary cache settings (D10).
 *
 * @param summaryTtl     how long a computed summary may be served; the safety net if an eviction is missed
 * @param summaryMaxSize maximum number of cached summaries (one per {@code expiringWithinDays} value, 1–365)
 */
@ConfigurationProperties("app.cache")
public record SummaryCacheProperties(Duration summaryTtl, long summaryMaxSize) {

    public SummaryCacheProperties {
        Objects.requireNonNull(summaryTtl, "app.cache.summary-ttl");
        if (summaryTtl.isNegative() || summaryTtl.isZero()) {
            throw new IllegalArgumentException("app.cache.summary-ttl must be positive, was " + summaryTtl);
        }
        if (summaryMaxSize < 1) {
            throw new IllegalArgumentException("app.cache.summary-max-size must be >= 1, was " + summaryMaxSize);
        }
    }
}
