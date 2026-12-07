package com.chubb.apac.policy.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/** The full 4 × 4 transition table of NOTES.md A9. */
class PolicyStatusTest {

    @ParameterizedTest(name = "{0} -> {1} allowed: {2}")
    @CsvSource({
            "PENDING,   ACTIVE,    true",
            "PENDING,   CANCELLED, true",
            "PENDING,   EXPIRED,   false",
            "PENDING,   PENDING,   false",
            "ACTIVE,    EXPIRED,   true",
            "ACTIVE,    CANCELLED, true",
            "ACTIVE,    PENDING,   false",
            "ACTIVE,    ACTIVE,    false",
            "EXPIRED,   ACTIVE,    false",
            "EXPIRED,   PENDING,   false",
            "EXPIRED,   CANCELLED, false",
            "EXPIRED,   EXPIRED,   false",
            "CANCELLED, ACTIVE,    false",
            "CANCELLED, PENDING,   false",
            "CANCELLED, EXPIRED,   false",
            "CANCELLED, CANCELLED, false"
    })
    void should_allowOnlyTheTransitionsOfA9(PolicyStatus from, PolicyStatus to, boolean allowed) {
        assertThat(from.canTransitionTo(to)).isEqualTo(allowed);
    }

    @ParameterizedTest
    @EnumSource(value = PolicyStatus.class, names = {"EXPIRED", "CANCELLED"})
    void should_beTerminal_when_expiredOrCancelled(PolicyStatus status) {
        assertThat(status.isTerminal()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = PolicyStatus.class, names = {"PENDING", "ACTIVE"})
    void should_notBeTerminal_when_pendingOrActive(PolicyStatus status) {
        assertThat(status.isTerminal()).isFalse();
    }
}
