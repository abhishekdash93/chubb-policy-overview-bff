package com.chubb.apac.policy.domain.model;

import com.chubb.apac.policy.domain.exception.InvalidSearchCriteriaException;
import java.time.LocalDate;
import java.util.Set;

/**
 * Filters for the policy list. Every filter is optional and they combine with AND; values inside one
 * set combine with OR (D18). {@code expiringWithinDays} means ACTIVE policies whose expiry date is
 * between today and today + N days (A1, D22).
 *
 * @param text free-text search over policy number, policyholder name and underwriter (A5)
 */
public record PolicySearchCriteria(
        Set<PolicyStatus> statuses,
        Set<LineOfBusiness> linesOfBusiness,
        Set<Region> regions,
        LocalDate effectiveDateFrom,
        LocalDate effectiveDateTo,
        String text,
        Boolean flagged,
        Integer expiringWithinDays) {

    public static final PolicySearchCriteria NONE =
            new PolicySearchCriteria(null, null, null, null, null, null, null, null);

    public PolicySearchCriteria {
        statuses = statuses == null ? Set.of() : Set.copyOf(statuses);
        linesOfBusiness = linesOfBusiness == null ? Set.of() : Set.copyOf(linesOfBusiness);
        regions = regions == null ? Set.of() : Set.copyOf(regions);
        text = text == null || text.isBlank() ? null : text.strip();
        if (effectiveDateFrom != null && effectiveDateTo != null && effectiveDateFrom.isAfter(effectiveDateTo)) {
            throw new InvalidSearchCriteriaException("effectiveDateFrom (%s) must not be after effectiveDateTo (%s)."
                    .formatted(effectiveDateFrom, effectiveDateTo));
        }
    }
}
