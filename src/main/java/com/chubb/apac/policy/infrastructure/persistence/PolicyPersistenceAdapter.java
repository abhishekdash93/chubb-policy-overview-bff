package com.chubb.apac.policy.infrastructure.persistence;

import com.chubb.apac.policy.domain.exception.PolicyNotFoundException;
import com.chubb.apac.policy.domain.model.PageQuery;
import com.chubb.apac.policy.domain.model.PageResult;
import com.chubb.apac.policy.domain.model.Policy;
import com.chubb.apac.policy.domain.model.PolicySearchCriteria;
import com.chubb.apac.policy.domain.model.PolicySort;
import com.chubb.apac.policy.domain.model.PolicyStatus;
import com.chubb.apac.policy.domain.model.PolicySummary.PremiumTotal;
import com.chubb.apac.policy.domain.model.SortDirection;
import com.chubb.apac.policy.domain.port.PolicyRepository;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Implements the domain's {@link PolicyRepository} with Spring Data JPA, plus JDBC for the batched flag update. */
@Component
class PolicyPersistenceAdapter implements PolicyRepository {

    /**
     * One statement per ID (D16). The WHERE clause makes each update atomic and idempotent: under
     * concurrency the row lock makes a second writer re-read {@code flagged_for_review = TRUE} and
     * update 0 rows, so an ID is never reported as newly flagged twice. No RETURNING (not portable).
     */
    static final String FLAG_IF_NOT_FLAGGED_SQL = """
            UPDATE policy
               SET flagged_for_review = TRUE, version = version + 1, updated_at = ?
             WHERE id = ? AND flagged_for_review = FALSE""";

    private final SpringDataPolicyRepository repository;
    private final JdbcTemplate jdbc;

    PolicyPersistenceAdapter(SpringDataPolicyRepository repository, JdbcTemplate jdbc) {
        this.repository = repository;
        this.jdbc = jdbc;
    }

    @Override
    public PageResult<Policy> search(PolicySearchCriteria criteria, PageQuery page, LocalDate today) {
        PageRequest request = PageRequest.of(page.page(), page.size(), toSpringSort(page.sort()));
        Page<PolicyEntity> result = repository.findAll(PolicySpecifications.matching(criteria, today), request);
        return new PageResult<>(
                result.getContent().stream().map(PolicyEntityMapper::toDomain).toList(),
                page.page(),
                page.size(),
                result.getTotalElements(),
                result.getTotalPages());
    }

    @Override
    public Optional<Policy> findById(UUID id) {
        return repository.findById(id).map(PolicyEntityMapper::toDomain);
    }

    @Override
    public Set<UUID> findExistingIds(Collection<UUID> ids) {
        return ids.isEmpty() ? Set.of() : Set.copyOf(repository.findExistingIds(ids));
    }

    /**
     * Sends the conditional UPDATEs as one JDBC batch in the caller's transaction (the JPA
     * transaction manager exposes the same connection to {@link JdbcTemplate}). Update count 1 means
     * newly flagged; 0 means already flagged or unknown. A driver that reports SUCCESS_NO_INFO
     * cannot tell us which IDs changed, so we fail rather than guess.
     */
    @Override
    public Set<UUID> flagIfNotFlagged(Collection<UUID> ids, Instant now) {
        if (ids.isEmpty()) {
            return Set.of();
        }
        List<UUID> ordered = new ArrayList<>(ids);
        OffsetDateTime updatedAt = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
        int[] counts = jdbc.batchUpdate(FLAG_IF_NOT_FLAGGED_SQL, ordered, ordered.size(), (ps, id) -> {
            ps.setObject(1, updatedAt);
            ps.setObject(2, id);
        })[0];

        Set<UUID> flagged = new HashSet<>();
        for (int i = 0; i < counts.length; i++) {
            if (counts[i] == Statement.SUCCESS_NO_INFO) {
                throw new IllegalStateException(
                        "JDBC driver returned SUCCESS_NO_INFO for a flag update; cannot tell which policies changed");
            }
            if (counts[i] == 1) {
                flagged.add(ordered.get(i));
            }
        }
        return Set.copyOf(flagged);
    }

    @Override
    public Map<UUID, String> findPolicyNumbers(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<UUID, String> numbers = new HashMap<>();
        repository.findPolicyNumbers(ids).forEach(row -> numbers.put(row.id(), row.policyNumber()));
        return Map.copyOf(numbers);
    }

    /** Loads the entity and changes it; the UPDATE (with the version check) runs at flush/commit. */
    @Override
    public void changeStatus(UUID id, PolicyStatus newStatus, Instant now) {
        PolicyEntity entity = repository.findById(id).orElseThrow(() -> new PolicyNotFoundException(id));
        entity.changeStatus(newStatus, now);
    }

    @Override
    public Map<PolicyStatus, Long> countByStatus() {
        Map<PolicyStatus, Long> counts = new EnumMap<>(PolicyStatus.class);
        repository.countGroupedByStatus().forEach(row -> counts.put(row.status(), row.count()));
        return counts;
    }

    @Override
    public List<PremiumTotal> sumPremiumByLineOfBusinessAndCurrency() {
        return repository.sumPremiumGroupedByLineOfBusinessAndCurrency().stream()
                .map(row -> new PremiumTotal(row.lineOfBusiness(), row.currency(), row.total()))
                .toList();
    }

    @Override
    public long countActiveExpiringBetween(LocalDate from, LocalDate to) {
        return repository.countByStatusAndExpiryDateBetween(PolicyStatus.ACTIVE, from, to);
    }

    @Override
    public long countFlagged() {
        return repository.countByFlaggedForReviewTrue();
    }

    /** Requested sort plus the ID ascending as tie-breaker, so offset pages never repeat or skip rows (D9). */
    static Sort toSpringSort(PolicySort sort) {
        Sort.Direction direction = sort.direction() == SortDirection.ASC ? Sort.Direction.ASC : Sort.Direction.DESC;
        return Sort.by(new Sort.Order(direction, propertyOf(sort)), Sort.Order.asc("id"));
    }

    private static String propertyOf(PolicySort sort) {
        return switch (sort.field()) {
            case POLICY_NUMBER -> "policyNumber";
            case POLICYHOLDER_NAME -> "policyholderName";
            case PREMIUM_AMOUNT -> "premiumAmount";
            case EFFECTIVE_DATE -> "effectiveDate";
            case EXPIRY_DATE -> "expiryDate";
            case STATUS -> "status";
        };
    }
}
