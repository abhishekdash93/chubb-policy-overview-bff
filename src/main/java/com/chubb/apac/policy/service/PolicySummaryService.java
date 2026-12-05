package com.chubb.apac.policy.service;

import com.chubb.apac.policy.domain.model.PolicySummary;
import com.chubb.apac.policy.domain.model.PolicySummary.ExpiringSoon;
import com.chubb.apac.policy.domain.port.PolicyRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Dashboard headline figures, aggregated in the database (D6). Global, not filtered (A10).
 * "Expiring soon" = ACTIVE with expiry between today and today + N days (A1).
 */
@Service
@Transactional(readOnly = true)
public class PolicySummaryService {

    private final PolicyRepository policies;
    private final Clock clock;

    public PolicySummaryService(PolicyRepository policies, Clock clock) {
        this.policies = policies;
        this.clock = clock;
    }

    public PolicySummary getSummary(int expiringWithinDays) {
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
