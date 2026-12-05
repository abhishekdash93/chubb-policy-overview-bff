package com.chubb.apac.policy.service;

import com.chubb.apac.policy.domain.exception.PolicyNotFoundException;
import com.chubb.apac.policy.domain.model.PageQuery;
import com.chubb.apac.policy.domain.model.PageResult;
import com.chubb.apac.policy.domain.model.Policy;
import com.chubb.apac.policy.domain.model.PolicySearchCriteria;
import com.chubb.apac.policy.domain.port.PolicyRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read use cases: search the policy list and fetch one policy. */
@Service
@Transactional(readOnly = true)
public class PolicyQueryService {

    private final PolicyRepository policies;
    private final Clock clock;

    public PolicyQueryService(PolicyRepository policies, Clock clock) {
        this.policies = policies;
        this.clock = clock;
    }

    public PageResult<Policy> search(PolicySearchCriteria criteria, PageQuery page) {
        return policies.search(criteria, page, LocalDate.now(clock));
    }

    public Policy getById(UUID id) {
        return policies.findById(id).orElseThrow(() -> new PolicyNotFoundException(id));
    }
}
