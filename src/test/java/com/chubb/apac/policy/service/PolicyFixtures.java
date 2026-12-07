package com.chubb.apac.policy.service;

import com.chubb.apac.policy.domain.model.Currency;
import com.chubb.apac.policy.domain.model.LineOfBusiness;
import com.chubb.apac.policy.domain.model.Policy;
import com.chubb.apac.policy.domain.model.PolicyStatus;
import com.chubb.apac.policy.domain.model.Region;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

final class PolicyFixtures {

    private PolicyFixtures() {
    }

    static Policy policy(UUID id) {
        return new Policy(id, "POL-004217", "Tan Wei Ming", LineOfBusiness.PROPERTY, PolicyStatus.ACTIVE,
                new BigDecimal("125000.50"), Currency.SGD, LocalDate.of(2025, 3, 1), LocalDate.of(2026, 3, 1),
                Region.SINGAPORE, "Priya Nair", false, Instant.parse("2025-02-14T03:21:07Z"),
                Instant.parse("2025-02-14T03:21:07Z"));
    }
}
