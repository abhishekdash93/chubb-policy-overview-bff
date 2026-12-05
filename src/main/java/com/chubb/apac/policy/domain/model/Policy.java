package com.chubb.apac.policy.domain.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * An insurance policy: the 14 business fields of the brief. The technical optimistic-locking
 * version is a persistence concern and deliberately not part of the domain (D16).
 */
public record Policy(
        UUID id,
        String policyNumber,
        String policyholderName,
        LineOfBusiness lineOfBusiness,
        PolicyStatus status,
        BigDecimal premiumAmount,
        Currency currency,
        LocalDate effectiveDate,
        LocalDate expiryDate,
        Region region,
        String underwriter,
        boolean flaggedForReview,
        Instant createdAt,
        Instant updatedAt) {
}
