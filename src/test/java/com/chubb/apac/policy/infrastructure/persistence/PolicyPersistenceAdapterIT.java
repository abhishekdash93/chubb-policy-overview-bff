package com.chubb.apac.policy.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.chubb.apac.policy.AbstractIntegrationTest;
import com.chubb.apac.policy.domain.model.LineOfBusiness;
import com.chubb.apac.policy.domain.model.PageQuery;
import com.chubb.apac.policy.domain.model.PageResult;
import com.chubb.apac.policy.domain.model.Policy;
import com.chubb.apac.policy.domain.model.PolicySearchCriteria;
import com.chubb.apac.policy.domain.model.PolicySort;
import com.chubb.apac.policy.domain.model.PolicySortField;
import com.chubb.apac.policy.domain.model.PolicyStatus;
import com.chubb.apac.policy.domain.model.PolicySummary.PremiumTotal;
import com.chubb.apac.policy.domain.model.Region;
import com.chubb.apac.policy.domain.model.SortDirection;
import com.chubb.apac.policy.domain.port.PolicyRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * The persistence adapter against the real seeded PostgreSQL. Every test runs in a transaction that
 * is rolled back, so the shared seed stays intact for other ITs.
 */
@Transactional
class PolicyPersistenceAdapterIT extends AbstractIntegrationTest {

    private static final LocalDate TODAY = LocalDate.now(ZoneOffset.UTC);
    private static final PageQuery FIRST_PAGE = new PageQuery(0, 100, PolicySort.DEFAULT);

    @Autowired
    private PolicyRepository policies;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void should_flagOnlyUnflaggedExistingPolicies_and_bumpVersionOnce() {
        List<UUID> unflagged = jdbc.queryForList(
                "SELECT id FROM policy WHERE NOT flagged_for_review ORDER BY policy_number LIMIT 2", UUID.class);
        UUID alreadyFlagged = jdbc.queryForObject(
                "SELECT id FROM policy WHERE flagged_for_review ORDER BY policy_number LIMIT 1", UUID.class);
        UUID unknown = UUID.randomUUID();
        Instant now = Instant.parse("2026-03-15T10:00:00Z");

        Set<UUID> flagged = policies.flagIfNotFlagged(
                List.of(unflagged.get(0), alreadyFlagged, unknown, unflagged.get(1)), now);

        assertThat(flagged).containsExactlyInAnyOrderElementsOf(unflagged);
        assertThat(versionOf(unflagged.get(0))).isEqualTo(1);
        assertThat(versionOf(alreadyFlagged)).isZero();
        assertThat(jdbc.queryForObject("SELECT updated_at FROM policy WHERE id = ?", java.sql.Timestamp.class,
                unflagged.get(0)).toInstant()).isEqualTo(now);

        assertThat(policies.flagIfNotFlagged(unflagged, now)).as("second call changes nothing").isEmpty();
        assertThat(versionOf(unflagged.get(0))).isEqualTo(1);
    }

    @Test
    void should_returnOnlyExistingIds_when_mixedWithUnknown() {
        UUID existing = jdbc.queryForObject("SELECT id FROM policy LIMIT 1", UUID.class);

        assertThat(policies.findExistingIds(List.of(existing, UUID.randomUUID()))).containsExactly(existing);
    }

    @Test
    void should_findPolicyById_and_mapAllFields() {
        UUID id = jdbc.queryForObject("SELECT id FROM policy WHERE policy_number = (SELECT MIN(policy_number) FROM policy)",
                UUID.class);

        Policy policy = policies.findById(id).orElseThrow();

        assertThat(policy.id()).isEqualTo(id);
        assertThat(policy.policyNumber()).matches("POL-\\d{6}");
        assertThat(policy.expiryDate()).isAfter(policy.effectiveDate());
        assertThat(policies.findById(UUID.randomUUID())).isEmpty();
    }

    @Test
    void should_applyAllFiltersWithAnd_and_valuesWithOr() {
        PolicySearchCriteria criteria = new PolicySearchCriteria(
                Set.of(PolicyStatus.ACTIVE, PolicyStatus.PENDING), Set.of(LineOfBusiness.PROPERTY),
                Set.of(Region.SINGAPORE, Region.JAPAN), null, null, null, null, null);

        PageResult<Policy> page = policies.search(criteria, FIRST_PAGE, TODAY);

        assertThat(page.totalElements()).isEqualTo(count("""
                SELECT COUNT(*) FROM policy WHERE status IN ('ACTIVE', 'PENDING') AND line_of_business = 'PROPERTY'
                  AND region IN ('SINGAPORE', 'JAPAN')"""));
        assertThat(page.content()).isNotEmpty().allSatisfy(p -> {
            assertThat(p.status()).isIn(PolicyStatus.ACTIVE, PolicyStatus.PENDING);
            assertThat(p.lineOfBusiness()).isEqualTo(LineOfBusiness.PROPERTY);
            assertThat(p.region()).isIn(Region.SINGAPORE, Region.JAPAN);
        });
    }

    @Test
    void should_filterEffectiveDateRangeInclusive() {
        LocalDate from = TODAY.minusDays(200);
        LocalDate to = TODAY.minusDays(100);

        PageResult<Policy> page = policies.search(
                new PolicySearchCriteria(null, null, null, from, to, null, null, null), FIRST_PAGE, TODAY);

        assertThat(page.totalElements()).isEqualTo(count(
                "SELECT COUNT(*) FROM policy WHERE effective_date BETWEEN CURRENT_DATE - 200 AND CURRENT_DATE - 100"));
        assertThat(page.content()).allSatisfy(p -> assertThat(p.effectiveDate()).isBetween(from, to));
    }

    @Test
    void should_searchTextCaseInsensitively_acrossNumberNameAndUnderwriter() {
        assertThat(search("TAN WEI").content()).isNotEmpty()
                .allSatisfy(p -> assertThat(p.policyholderName()).containsIgnoringCase("tan wei"));
        assertThat(search("priya").content()).isNotEmpty()
                .allSatisfy(p -> assertThat(p.underwriter()).isEqualTo("Priya Nair"));
        String number = jdbc.queryForObject("SELECT MIN(policy_number) FROM policy", String.class);
        assertThat(search(number.toLowerCase()).content()).extracting(Policy::policyNumber).containsExactly(number);
    }

    @Test
    void should_treatLikeWildcardsLiterally_when_searching() {
        assertThat(search("%").totalElements()).isZero();
        assertThat(search("__").totalElements()).isZero();
        assertThat(search("O'Connor").totalElements()).isEqualTo(count(
                "SELECT COUNT(*) FROM policy WHERE underwriter = 'James O''Connor'"));
    }

    @Test
    void should_filterFlaggedAndExpiringSoon_consistentlyWithSummaryQueries() {
        PageResult<Policy> flagged = policies.search(
                new PolicySearchCriteria(null, null, null, null, null, null, true, null), FIRST_PAGE, TODAY);
        PageResult<Policy> expiring = policies.search(
                new PolicySearchCriteria(null, null, null, null, null, null, null, 30), FIRST_PAGE, TODAY);

        assertThat(flagged.totalElements()).isEqualTo(policies.countFlagged()).isEqualTo(12);
        assertThat(expiring.totalElements())
                .isEqualTo(policies.countActiveExpiringBetween(TODAY, TODAY.plusDays(30)))
                .isPositive();
        assertThat(expiring.content()).allSatisfy(p -> {
            assertThat(p.status()).isEqualTo(PolicyStatus.ACTIVE);
            assertThat(p.expiryDate()).isBetween(TODAY, TODAY.plusDays(30));
        });
    }

    @Test
    void should_neverRepeatOrSkipRows_when_pagingWithManyTies() {
        PolicySort byStatus = new PolicySort(PolicySortField.STATUS, SortDirection.ASC);
        List<UUID> seen = new ArrayList<>();
        PageResult<Policy> page;
        int pageNumber = 0;
        do {
            page = policies.search(PolicySearchCriteria.NONE, new PageQuery(pageNumber++, 7, byStatus), TODAY);
            page.content().forEach(p -> seen.add(p.id()));
        } while (pageNumber < page.totalPages());

        assertThat(seen).hasSize(240).doesNotHaveDuplicates();
        assertThat(new HashSet<>(seen)).hasSize((int) count("SELECT COUNT(*) FROM policy"));
    }

    @Test
    void should_sortByRequestedField() {
        PageResult<Policy> page = policies.search(PolicySearchCriteria.NONE,
                new PageQuery(0, 50, new PolicySort(PolicySortField.PREMIUM_AMOUNT, SortDirection.DESC)), TODAY);

        assertThat(page.content()).extracting(Policy::premiumAmount)
                .isSortedAccordingTo((a, b) -> b.compareTo(a));
        assertThat(page.content().getFirst().premiumAmount())
                .isEqualByComparingTo(jdbc.queryForObject("SELECT MAX(premium_amount) FROM policy", BigDecimal.class));
    }

    @Test
    void should_aggregateInTheDatabase_matchingDirectSql() {
        Map<PolicyStatus, Long> byStatus = policies.countByStatus();
        List<PremiumTotal> premiums = policies.sumPremiumByLineOfBusinessAndCurrency();

        assertThat(byStatus.get(PolicyStatus.ACTIVE)).isEqualTo(count("SELECT COUNT(*) FROM policy WHERE status = 'ACTIVE'"));
        assertThat(byStatus.values().stream().mapToLong(Long::longValue).sum()).isEqualTo(240);
        assertThat(premiums.stream().map(PremiumTotal::total).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo(jdbc.queryForObject("SELECT SUM(premium_amount) FROM policy", BigDecimal.class));
        assertThat(premiums).hasSize((int) count(
                "SELECT COUNT(*) FROM (SELECT DISTINCT line_of_business, currency FROM policy) t"));
    }

    private PageResult<Policy> search(String text) {
        return policies.search(new PolicySearchCriteria(null, null, null, null, null, text, null, null),
                FIRST_PAGE, TODAY);
    }

    private long versionOf(UUID id) {
        return count("SELECT version FROM policy WHERE id = '" + id + "'");
    }

    private long count(String sql) {
        Long value = jdbc.queryForObject(sql, Long.class);
        return value == null ? 0 : value;
    }
}
