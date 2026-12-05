package com.chubb.apac.policy.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.chubb.apac.policy.domain.model.PolicySort;
import com.chubb.apac.policy.domain.model.PolicySortField;
import com.chubb.apac.policy.domain.model.SortDirection;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ParameterizedPreparedStatementSetter;

/** Branches a real PostgreSQL never reaches; everything else is covered by PolicyPersistenceAdapterIT. */
class PolicyPersistenceAdapterTest {

    private static final Instant NOW = Instant.parse("2026-12-05T00:00:00Z");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final PolicyPersistenceAdapter adapter =
            new PolicyPersistenceAdapter(mock(SpringDataPolicyRepository.class), jdbc);

    @Test
    void should_failRatherThanGuess_when_driverReportsSuccessNoInfo() {
        when(jdbc.batchUpdate(eq(PolicyPersistenceAdapter.FLAG_IF_NOT_FLAGGED_SQL), anyCollection(), anyInt(),
                any(ParameterizedPreparedStatementSetter.class)))
                .thenReturn(new int[][] {{1, Statement.SUCCESS_NO_INFO}});

        assertThatThrownBy(() -> adapter.flagIfNotFlagged(List.of(UUID.randomUUID(), UUID.randomUUID()), NOW))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SUCCESS_NO_INFO");
    }

    @Test
    void should_returnOnlyIdsWithUpdateCountOne() {
        UUID updated = UUID.randomUUID();
        UUID unchanged = UUID.randomUUID();
        when(jdbc.batchUpdate(eq(PolicyPersistenceAdapter.FLAG_IF_NOT_FLAGGED_SQL), anyCollection(), anyInt(),
                any(ParameterizedPreparedStatementSetter.class)))
                .thenReturn(new int[][] {{0, 1}});

        assertThat(adapter.flagIfNotFlagged(List.of(unchanged, updated), NOW)).containsExactly(updated);
    }

    @Test
    void should_notTouchTheDatabase_when_noIdsGiven() {
        assertThat(adapter.flagIfNotFlagged(List.of(), NOW)).isEmpty();
        assertThat(adapter.findExistingIds(List.of())).isEmpty();
        verifyNoInteractions(jdbc);
    }

    @Test
    void should_appendIdAscendingAsTieBreaker_toEverySort() {
        Sort sort = PolicyPersistenceAdapter.toSpringSort(
                new PolicySort(PolicySortField.POLICYHOLDER_NAME, SortDirection.DESC));

        assertThat(sort.toList()).containsExactly(Sort.Order.desc("policyholderName"), Sort.Order.asc("id"));
    }
}
