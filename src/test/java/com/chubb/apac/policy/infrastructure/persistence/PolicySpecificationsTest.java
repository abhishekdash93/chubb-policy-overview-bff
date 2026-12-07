package com.chubb.apac.policy.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** The LIKE escaping is pure logic; the generated SQL itself is checked against PostgreSQL in PolicyPersistenceAdapterIT. */
class PolicySpecificationsTest {

    @Test
    void should_leaveOrdinaryTextUnchanged_includingQuotes() {
        assertThat(PolicySpecifications.escapeLike("tan wei")).isEqualTo("tan wei");
        assertThat(PolicySpecifications.escapeLike("O'Connor")).isEqualTo("O'Connor");
    }

    @Test
    void should_escapeLikeWildcards_soTheyMatchLiterally() {
        assertThat(PolicySpecifications.escapeLike("100%")).isEqualTo("100\\%");
        assertThat(PolicySpecifications.escapeLike("a_b")).isEqualTo("a\\_b");
    }

    @Test
    void should_escapeTheEscapeCharacterItself() {
        assertThat(PolicySpecifications.escapeLike("c:\\temp")).isEqualTo("c:\\\\temp");
        assertThat(PolicySpecifications.escapeLike("%_\\")).isEqualTo("\\%\\_\\\\");
    }
}
