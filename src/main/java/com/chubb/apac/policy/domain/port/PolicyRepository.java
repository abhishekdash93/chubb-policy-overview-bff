package com.chubb.apac.policy.domain.port;

import com.chubb.apac.policy.domain.model.PageQuery;
import com.chubb.apac.policy.domain.model.PageResult;
import com.chubb.apac.policy.domain.model.Policy;
import com.chubb.apac.policy.domain.model.PolicySearchCriteria;
import com.chubb.apac.policy.domain.model.PolicyStatus;
import com.chubb.apac.policy.domain.model.PolicySummary.PremiumTotal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Port for reading and flagging policies, implemented in the persistence infrastructure.
 * Callers pass "today" and "now" in, so the domain's notion of time comes from one clock.
 */
public interface PolicyRepository {

    /** One page of policies matching the criteria, sorted as requested with the ID as tie-breaker. */
    PageResult<Policy> search(PolicySearchCriteria criteria, PageQuery page, LocalDate today);

    Optional<Policy> findById(UUID id);

    /** The subset of {@code ids} that exist. */
    Set<UUID> findExistingIds(Collection<UUID> ids);

    /**
     * Sets {@code flaggedForReview} on each policy that exists and is not yet flagged, atomically per
     * policy (D16).
     *
     * @return exactly the IDs this call changed; already-flagged and unknown IDs are not included
     */
    Set<UUID> flagIfNotFlagged(Collection<UUID> ids, Instant now);

    /** Policy number per ID, for the IDs that exist. */
    Map<UUID, String> findPolicyNumbers(Collection<UUID> ids);

    /**
     * Sets the status of an existing policy and bumps {@code updatedAt}. Goes through the
     * optimistic-locking version (D16), so a concurrent change to the same policy fails the
     * caller's transaction instead of being overwritten.
     */
    void changeStatus(UUID id, PolicyStatus newStatus, Instant now);

    /** Count per status; statuses without policies may be absent. */
    Map<PolicyStatus, Long> countByStatus();

    /** Total premium per line of business and currency. */
    List<PremiumTotal> sumPremiumByLineOfBusinessAndCurrency();

    /** ACTIVE policies whose expiry date is between {@code from} and {@code to}, both inclusive. */
    long countActiveExpiringBetween(LocalDate from, LocalDate to);

    long countFlagged();
}
