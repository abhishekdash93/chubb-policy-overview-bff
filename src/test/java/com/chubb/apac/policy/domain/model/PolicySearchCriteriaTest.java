package com.chubb.apac.policy.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.chubb.apac.policy.domain.exception.InvalidSearchCriteriaException;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class PolicySearchCriteriaTest {

    private static final LocalDate JAN_1 = LocalDate.of(2025, 1, 1);
    private static final LocalDate JUN_1 = LocalDate.of(2025, 6, 1);

    @Test
    void should_reject_when_effectiveDateFromIsAfterTo() {
        assertThatThrownBy(() -> criteria(JUN_1, JAN_1, null))
                .isInstanceOf(InvalidSearchCriteriaException.class)
                .hasMessageContaining("2025-06-01")
                .hasMessageContaining("2025-01-01");
    }

    @Test
    void should_accept_when_dateRangeIsOneDay() {
        assertThat(criteria(JAN_1, JAN_1, null).effectiveDateFrom()).isEqualTo(JAN_1);
    }

    @Test
    void should_normaliseMissingValues_when_nullsGiven() {
        PolicySearchCriteria criteria = PolicySearchCriteria.NONE;

        assertThat(criteria.statuses()).isEmpty();
        assertThat(criteria.linesOfBusiness()).isEmpty();
        assertThat(criteria.regions()).isEmpty();
        assertThat(criteria.text()).isNull();
    }

    @Test
    void should_stripText_and_treatBlankAsNoFilter() {
        assertThat(criteria(null, null, "  tan  ").text()).isEqualTo("tan");
        assertThat(criteria(null, null, "   ").text()).isNull();
    }

    private static PolicySearchCriteria criteria(LocalDate from, LocalDate to, String text) {
        return new PolicySearchCriteria(null, null, null, from, to, text, null, null);
    }
}
