package com.chubb.apac.policy.domain.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Global headline figures for the dashboard (A10). Premium totals are per line of business and
 * currency, never converted (A4).
 *
 * @param countsByStatus one entry for every status, 0 included
 * @param flaggedCount   policies with {@code flaggedForReview = true} (D19)
 */
public record PolicySummary(
        Map<PolicyStatus, Long> countsByStatus,
        List<PremiumTotal> premiumByLineOfBusiness,
        ExpiringSoon expiringSoon,
        long flaggedCount,
        Instant generatedAt) {

    public PolicySummary {
        EnumMap<PolicyStatus, Long> complete = new EnumMap<>(PolicyStatus.class);
        for (PolicyStatus status : PolicyStatus.values()) {
            complete.put(status, countsByStatus.getOrDefault(status, 0L));
        }
        countsByStatus = Collections.unmodifiableMap(complete);
        premiumByLineOfBusiness = List.copyOf(premiumByLineOfBusiness);
    }

    public record PremiumTotal(LineOfBusiness lineOfBusiness, Currency currency, BigDecimal total) {
    }

    /** ACTIVE policies whose expiry date is between today and today + {@code withinDays} (A1). */
    public record ExpiringSoon(int withinDays, long count) {
    }
}
