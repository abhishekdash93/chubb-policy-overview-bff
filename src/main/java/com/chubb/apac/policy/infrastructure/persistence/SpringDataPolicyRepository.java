package com.chubb.apac.policy.infrastructure.persistence;

import com.chubb.apac.policy.domain.model.PolicyStatus;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Spring Data access to {@code policy}. Aggregates run in the database (D6); never load all rows. */
interface SpringDataPolicyRepository extends JpaRepository<PolicyEntity, UUID>, JpaSpecificationExecutor<PolicyEntity> {

    @Query("select p.id from PolicyEntity p where p.id in :ids")
    Set<UUID> findExistingIds(@Param("ids") Collection<UUID> ids);

    @Query("""
            select new com.chubb.apac.policy.infrastructure.persistence.PolicyNumberRow(p.id, p.policyNumber)
            from PolicyEntity p
            where p.id in :ids""")
    List<PolicyNumberRow> findPolicyNumbers(@Param("ids") Collection<UUID> ids);

    @Query("""
            select new com.chubb.apac.policy.infrastructure.persistence.StatusCountRow(p.status, count(p))
            from PolicyEntity p
            group by p.status""")
    List<StatusCountRow> countGroupedByStatus();

    @Query("""
            select new com.chubb.apac.policy.infrastructure.persistence.PremiumTotalRow(
                       p.lineOfBusiness, p.currency, sum(p.premiumAmount))
            from PolicyEntity p
            group by p.lineOfBusiness, p.currency
            order by p.lineOfBusiness, p.currency""")
    List<PremiumTotalRow> sumPremiumGroupedByLineOfBusinessAndCurrency();

    long countByStatusAndExpiryDateBetween(PolicyStatus status, LocalDate from, LocalDate to);

    long countByFlaggedForReviewTrue();
}
