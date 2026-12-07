package com.chubb.apac.policy.service;

import com.chubb.apac.policy.domain.exception.DuplicatePolicyIdsException;
import com.chubb.apac.policy.domain.model.FlagResult;
import com.chubb.apac.policy.domain.model.PolicyFlaggedEvent;
import com.chubb.apac.policy.domain.port.PolicyEventPublisher;
import com.chubb.apac.policy.domain.port.PolicyRepository;
import com.chubb.apac.policy.domain.port.PolicySummaryCacheInvalidator;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Bulk "flag for review" (A2): idempotent and partial-success. Each requested ID ends up in exactly
 * one of flagged / already flagged / not found, in request order. When anything was newly flagged, the
 * summary cache is evicted and one {@code PolicyFlaggedForReview} event per newly flagged policy is
 * published, both after commit (D10, D11).
 */
@Service
public class PolicyFlaggingService {

    private final PolicyRepository policies;
    private final PolicySummaryCacheInvalidator summaryCache;
    private final PolicyEventPublisher events;
    private final Clock clock;

    public PolicyFlaggingService(PolicyRepository policies, PolicySummaryCacheInvalidator summaryCache,
                                 PolicyEventPublisher events, Clock clock) {
        this.policies = policies;
        this.summaryCache = summaryCache;
        this.events = events;
        this.clock = clock;
    }

    /**
     * @param reason optional context from the request, carried into each event; may be {@code null}
     */
    @Transactional
    public FlagResult flag(List<UUID> policyIds, String reason) {
        rejectDuplicates(policyIds);

        Set<UUID> newlyFlagged = policies.flagIfNotFlagged(policyIds, Instant.now(clock));
        if (!newlyFlagged.isEmpty()) {
            summaryCache.evictSummaries(); // runs after commit; nothing to evict if nothing changed
        }

        List<UUID> notNewlyFlagged = policyIds.stream().filter(id -> !newlyFlagged.contains(id)).toList();
        Set<UUID> existing = notNewlyFlagged.isEmpty() ? Set.of() : policies.findExistingIds(notNewlyFlagged);

        List<UUID> flagged = new ArrayList<>();
        List<UUID> alreadyFlagged = new ArrayList<>();
        List<UUID> notFound = new ArrayList<>();
        for (UUID id : policyIds) {
            if (newlyFlagged.contains(id)) {
                flagged.add(id);
            } else if (existing.contains(id)) {
                alreadyFlagged.add(id);
            } else {
                notFound.add(id);
            }
        }

        if (!flagged.isEmpty()) {
            events.publishFlagged(flaggedEvents(flagged, reason)); // after commit, off this thread (D26)
        }
        return new FlagResult(flagged, alreadyFlagged, notFound);
    }

    /** One event per newly flagged policy, in request order. Only these produce events (A2). */
    private List<PolicyFlaggedEvent> flaggedEvents(List<UUID> flagged, String reason) {
        Map<UUID, String> numbers = policies.findPolicyNumbers(flagged);
        return flagged.stream()
                .map(id -> new PolicyFlaggedEvent(id, numbers.get(id), reason))
                .toList();
    }

    private static void rejectDuplicates(List<UUID> policyIds) {
        Set<UUID> seen = new HashSet<>();
        Set<UUID> duplicates = new LinkedHashSet<>();
        for (UUID id : policyIds) {
            if (!seen.add(id)) {
                duplicates.add(id);
            }
        }
        if (!duplicates.isEmpty()) {
            throw new DuplicatePolicyIdsException(duplicates);
        }
    }
}
