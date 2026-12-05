package com.chubb.apac.policy.service;

import com.chubb.apac.policy.domain.exception.DuplicatePolicyIdsException;
import com.chubb.apac.policy.domain.model.FlagResult;
import com.chubb.apac.policy.domain.port.PolicyRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Bulk "flag for review" (A2): idempotent and partial-success. Each requested ID ends up in exactly
 * one of flagged / already flagged / not found, in request order.
 */
@Service
public class PolicyFlaggingService {

    private final PolicyRepository policies;
    private final Clock clock;

    public PolicyFlaggingService(PolicyRepository policies, Clock clock) {
        this.policies = policies;
        this.clock = clock;
    }

    @Transactional
    public FlagResult flag(List<UUID> policyIds) {
        rejectDuplicates(policyIds);

        Set<UUID> newlyFlagged = policies.flagIfNotFlagged(policyIds, Instant.now(clock));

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
        return new FlagResult(flagged, alreadyFlagged, notFound);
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
