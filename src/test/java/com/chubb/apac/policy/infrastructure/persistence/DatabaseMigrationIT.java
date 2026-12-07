package com.chubb.apac.policy.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.chubb.apac.policy.AbstractIntegrationTest;
import com.chubb.apac.policy.api.generated.model.Currency;
import com.chubb.apac.policy.api.generated.model.LineOfBusiness;
import com.chubb.apac.policy.api.generated.model.PolicyStatus;
import com.chubb.apac.policy.api.generated.model.Region;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** The real changelog applied with the default `seed` context: schema, seed volume and seed rules. */
class DatabaseMigrationIT extends AbstractIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void should_applySchemaAndSeed_but_notPerfData_when_defaultContext() {
        List<String> applied = jdbc.queryForList(
                "SELECT id FROM databasechangelog ORDER BY orderexecuted", String.class);

        assertThat(applied).containsExactly(
                "001-create-policy-table", "002-seed-policies", "003-create-processed-event");
        assertThat(count("SELECT COUNT(*) FROM policy")).isEqualTo(240);
    }

    @Test
    void should_coverEveryEnumValueOfTheContract_when_seeded() {
        assertThat(distinct("status")).containsExactlyInAnyOrderElementsOf(names(PolicyStatus.values()));
        assertThat(distinct("line_of_business")).containsExactlyInAnyOrderElementsOf(names(LineOfBusiness.values()));
        assertThat(distinct("region")).containsExactlyInAnyOrderElementsOf(names(Region.values()));
        assertThat(distinct("currency")).containsExactlyInAnyOrderElementsOf(names(Currency.values()));
    }

    @Test
    void should_useUsd_when_regionHasNoListedLocalCurrency() {
        assertThat(count("""
                SELECT COUNT(*) FROM policy
                WHERE region IN ('MALAYSIA', 'INDONESIA', 'PHILIPPINES') AND currency <> 'USD'""")).isZero();
        assertThat(count("""
                SELECT COUNT(*) FROM policy
                WHERE (region = 'SINGAPORE' AND currency NOT IN ('SGD', 'USD'))
                   OR (region = 'HONG_KONG' AND currency NOT IN ('HKD', 'USD'))
                   OR (region = 'AUSTRALIA' AND currency NOT IN ('AUD', 'USD'))
                   OR (region = 'JAPAN' AND currency NOT IN ('JPY', 'USD'))
                   OR (region = 'THAILAND' AND currency NOT IN ('THB', 'USD'))""")).isZero();
    }

    @Test
    void should_keepStatusConsistentWithDates_when_seededRelativeToToday() {
        assertThat(count("""
                SELECT COUNT(*) FROM policy WHERE status = 'ACTIVE'
                  AND (effective_date > CURRENT_DATE OR expiry_date <= CURRENT_DATE)""")).isZero();
        assertThat(count("SELECT COUNT(*) FROM policy WHERE status = 'EXPIRED' AND expiry_date >= CURRENT_DATE"))
                .isZero();
        assertThat(count("SELECT COUNT(*) FROM policy WHERE status = 'PENDING' AND effective_date <= CURRENT_DATE"))
                .isZero();
        assertThat(count("SELECT COUNT(*) FROM policy WHERE updated_at < created_at OR created_at > CURRENT_TIMESTAMP"))
                .isZero();
    }

    @Test
    void should_haveDemoDataForDashboardTiles_when_seeded() {
        long expiringSoon = count("""
                SELECT COUNT(*) FROM policy WHERE status = 'ACTIVE'
                  AND expiry_date BETWEEN CURRENT_DATE AND CURRENT_DATE + 30""");
        assertThat(expiringSoon).isGreaterThanOrEqualTo(5);
        assertThat(count("SELECT COUNT(*) FROM policy WHERE flagged_for_review")).isEqualTo(12);
    }

    private long count(String sql) {
        Long value = jdbc.queryForObject(sql, Long.class);
        return value == null ? 0 : value;
    }

    private List<String> distinct(String column) {
        return jdbc.queryForList("SELECT DISTINCT " + column + " FROM policy", String.class);
    }

    private static List<String> names(Enum<?>[] values) {
        return Arrays.stream(values).map(Enum::name).toList();
    }
}
