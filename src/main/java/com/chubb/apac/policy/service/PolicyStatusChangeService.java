package com.chubb.apac.policy.service;

import com.chubb.apac.policy.domain.exception.DuplicateEventException;
import com.chubb.apac.policy.domain.exception.InvalidStatusTransitionException;
import com.chubb.apac.policy.domain.exception.PolicyNotFoundException;
import com.chubb.apac.policy.domain.model.Policy;
import com.chubb.apac.policy.domain.model.PolicyStatus;
import com.chubb.apac.policy.domain.model.StatusChangeOutcome;
import com.chubb.apac.policy.domain.port.PolicyRepository;
import com.chubb.apac.policy.domain.port.PolicySummaryCacheInvalidator;
import com.chubb.apac.policy.domain.port.ProcessedEventRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Applies a consumed status-change event, effectively once (A9, D17). In one transaction:
 * <ol>
 *   <li>event ID already processed → {@link StatusChangeOutcome#DUPLICATE} (fast path, no exception);</li>
 *   <li>record the event ID <b>first</b>; a racing consumer that recorded it already makes this throw
 *       {@link DuplicateEventException} and the transaction rolls back;</li>
 *   <li>unknown policy → {@link PolicyNotFoundException}; same status → {@link StatusChangeOutcome#NO_OP}
 *       (still recorded); disallowed transition → {@link InvalidStatusTransitionException};</li>
 *   <li>otherwise change the status (optimistic lock, D16) and evict the summary cache after commit.</li>
 * </ol>
 * Ordering relies on the partition key (policyId); there is no timestamp comparison with
 * {@code updatedAt} (D17). A status change leaves the review flag alone (A11).
 */
@Service
public class PolicyStatusChangeService {

    private final PolicyRepository policies;
    private final ProcessedEventRepository processedEvents;
    private final PolicySummaryCacheInvalidator summaryCache;
    private final Clock clock;

    public PolicyStatusChangeService(PolicyRepository policies, ProcessedEventRepository processedEvents,
                                     PolicySummaryCacheInvalidator summaryCache, Clock clock) {
        this.policies = policies;
        this.processedEvents = processedEvents;
        this.summaryCache = summaryCache;
        this.clock = clock;
    }

    @Transactional
    public StatusChangeOutcome apply(UUID eventId, UUID policyId, PolicyStatus newStatus) {
        if (processedEvents.exists(eventId)) {
            return StatusChangeOutcome.DUPLICATE;
        }
        Instant now = Instant.now(clock);
        processedEvents.record(eventId, now);

        Policy policy = policies.findById(policyId).orElseThrow(() -> new PolicyNotFoundException(policyId));
        PolicyStatus current = policy.status();
        if (current == newStatus) {
            return StatusChangeOutcome.NO_OP;
        }
        if (!current.canTransitionTo(newStatus)) {
            throw new InvalidStatusTransitionException(policyId, current.name(), newStatus.name());
        }

        policies.changeStatus(policyId, newStatus, now);
        summaryCache.evictSummaries(); // after commit
        return StatusChangeOutcome.APPLIED;
    }
}
