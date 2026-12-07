package com.chubb.apac.policy.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.chubb.apac.policy.domain.exception.PolicyNotFoundException;
import com.chubb.apac.policy.domain.model.PageQuery;
import com.chubb.apac.policy.domain.model.PageResult;
import com.chubb.apac.policy.domain.model.Policy;
import com.chubb.apac.policy.domain.model.PolicySearchCriteria;
import com.chubb.apac.policy.domain.model.PolicySort;
import com.chubb.apac.policy.domain.port.PolicyRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PolicyQueryServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-03-15T23:30:00Z"), ZoneOffset.UTC);

    @Mock
    private PolicyRepository policies;

    private PolicyQueryService service;

    @BeforeEach
    void setUp() {
        service = new PolicyQueryService(policies, CLOCK);
    }

    @Test
    void should_searchWithTodayFromClock_when_searching() {
        PageQuery page = new PageQuery(0, 20, PolicySort.DEFAULT);
        PageResult<Policy> expected = new PageResult<>(List.of(), 0, 20, 0, 0);
        when(policies.search(PolicySearchCriteria.NONE, page, LocalDate.of(2026, 3, 15))).thenReturn(expected);

        PageResult<Policy> result = service.search(PolicySearchCriteria.NONE, page);

        assertThat(result).isSameAs(expected);
    }

    @Test
    void should_returnPolicy_when_itExists() {
        UUID id = UUID.randomUUID();
        Policy policy = PolicyFixtures.policy(id);
        when(policies.findById(id)).thenReturn(Optional.of(policy));

        assertThat(service.getById(id)).isSameAs(policy);
        verify(policies).findById(id);
    }

    @Test
    void should_throwNotFound_when_policyDoesNotExist() {
        UUID id = UUID.randomUUID();
        when(policies.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getById(id))
                .isInstanceOf(PolicyNotFoundException.class)
                .hasMessageContaining(id.toString());
    }
}
