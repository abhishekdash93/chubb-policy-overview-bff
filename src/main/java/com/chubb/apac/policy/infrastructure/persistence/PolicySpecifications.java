package com.chubb.apac.policy.infrastructure.persistence;

import com.chubb.apac.policy.domain.model.LineOfBusiness;
import com.chubb.apac.policy.domain.model.PolicySearchCriteria;
import com.chubb.apac.policy.domain.model.PolicyStatus;
import com.chubb.apac.policy.domain.model.Region;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.data.jpa.domain.Specification;

/**
 * One JPA {@link Specification} per list filter (D5), combined with AND by {@link #matching}.
 * Portable SQL only: case-insensitive search is {@code lower(col) LIKE pattern}, never {@code ILIKE} (A5).
 */
final class PolicySpecifications {

    static final char LIKE_ESCAPE = '\\';

    private PolicySpecifications() {
    }

    /** All non-empty filters of {@code criteria}, AND-combined; matches everything when none are set. */
    static Specification<PolicyEntity> matching(PolicySearchCriteria criteria, LocalDate today) {
        List<Specification<PolicyEntity>> specs = new ArrayList<>();
        if (!criteria.statuses().isEmpty()) {
            specs.add(statusIn(criteria.statuses()));
        }
        if (!criteria.linesOfBusiness().isEmpty()) {
            specs.add(lineOfBusinessIn(criteria.linesOfBusiness()));
        }
        if (!criteria.regions().isEmpty()) {
            specs.add(regionIn(criteria.regions()));
        }
        if (criteria.effectiveDateFrom() != null) {
            specs.add(effectiveOnOrAfter(criteria.effectiveDateFrom()));
        }
        if (criteria.effectiveDateTo() != null) {
            specs.add(effectiveOnOrBefore(criteria.effectiveDateTo()));
        }
        if (criteria.text() != null) {
            specs.add(textContains(criteria.text()));
        }
        if (criteria.flagged() != null) {
            specs.add(flagged(criteria.flagged()));
        }
        if (criteria.expiringWithinDays() != null) {
            specs.add(activeExpiringBetween(today, today.plusDays(criteria.expiringWithinDays())));
        }
        return Specification.allOf(specs);
    }

    static Specification<PolicyEntity> statusIn(Set<PolicyStatus> statuses) {
        return (root, query, cb) -> root.get("status").in(statuses);
    }

    static Specification<PolicyEntity> lineOfBusinessIn(Set<LineOfBusiness> linesOfBusiness) {
        return (root, query, cb) -> root.get("lineOfBusiness").in(linesOfBusiness);
    }

    static Specification<PolicyEntity> regionIn(Set<Region> regions) {
        return (root, query, cb) -> root.get("region").in(regions);
    }

    static Specification<PolicyEntity> effectiveOnOrAfter(LocalDate from) {
        return (root, query, cb) -> cb.greaterThanOrEqualTo(root.get("effectiveDate"), from);
    }

    static Specification<PolicyEntity> effectiveOnOrBefore(LocalDate to) {
        return (root, query, cb) -> cb.lessThanOrEqualTo(root.get("effectiveDate"), to);
    }

    /** Case-insensitive "contains" over policy number, policyholder name and underwriter. */
    static Specification<PolicyEntity> textContains(String text) {
        String pattern = "%" + escapeLike(text.toLowerCase(Locale.ROOT)) + "%";
        return (root, query, cb) -> cb.or(
                cb.like(cb.lower(root.get("policyNumber")), pattern, LIKE_ESCAPE),
                cb.like(cb.lower(root.get("policyholderName")), pattern, LIKE_ESCAPE),
                cb.like(cb.lower(root.get("underwriter")), pattern, LIKE_ESCAPE));
    }

    static Specification<PolicyEntity> flagged(boolean flagged) {
        return (root, query, cb) -> cb.equal(root.get("flaggedForReview"), flagged);
    }

    /** ACTIVE policies with expiry between {@code from} and {@code to}, inclusive (A1, D22). */
    static Specification<PolicyEntity> activeExpiringBetween(LocalDate from, LocalDate to) {
        return (root, query, cb) -> cb.and(
                cb.equal(root.get("status"), PolicyStatus.ACTIVE),
                cb.between(root.get("expiryDate"), from, to));
    }

    /** Makes {@code \ % _} match literally, so user input can't widen the search. */
    static String escapeLike(String value) {
        StringBuilder escaped = new StringBuilder(value.length());
        for (char c : value.toCharArray()) {
            if (c == LIKE_ESCAPE || c == '%' || c == '_') {
                escaped.append(LIKE_ESCAPE);
            }
            escaped.append(c);
        }
        return escaped.toString();
    }
}
