package com.chubb.apac.policy.api.mapper;

import com.chubb.apac.policy.api.InvalidRequestException;
import com.chubb.apac.policy.api.generated.model.ExpiringSoon;
import com.chubb.apac.policy.api.generated.model.FlagPoliciesResponse;
import com.chubb.apac.policy.api.generated.model.PolicyPage;
import com.chubb.apac.policy.api.generated.model.StatusCount;
import com.chubb.apac.policy.domain.model.FlagResult;
import com.chubb.apac.policy.domain.model.LineOfBusiness;
import com.chubb.apac.policy.domain.model.PageResult;
import com.chubb.apac.policy.domain.model.Policy;
import com.chubb.apac.policy.domain.model.PolicySearchCriteria;
import com.chubb.apac.policy.domain.model.PolicyStatus;
import com.chubb.apac.policy.domain.model.PolicySummary;
import com.chubb.apac.policy.domain.model.Region;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Hand-written mapping between the generated API DTOs and the domain (D14). Enums map by name;
 * {@code PolicyApiMapperTest} proves every value exists on both sides.
 */
public final class PolicyApiMapper {

    private PolicyApiMapper() {
    }

    // ---- request → domain ------------------------------------------------------------------

    public static PolicySearchCriteria toCriteria(
            List<com.chubb.apac.policy.api.generated.model.PolicyStatus> statuses,
            List<com.chubb.apac.policy.api.generated.model.LineOfBusiness> linesOfBusiness,
            List<com.chubb.apac.policy.api.generated.model.Region> regions,
            LocalDate effectiveDateFrom,
            LocalDate effectiveDateTo,
            String text,
            Boolean flagged,
            Integer expiringWithinDays) {
        return new PolicySearchCriteria(
                toDomainSet(statuses, PolicyStatus.class),
                toDomainSet(linesOfBusiness, LineOfBusiness.class),
                toDomainSet(regions, Region.class),
                effectiveDateFrom,
                effectiveDateTo,
                text,
                flagged,
                expiringWithinDays);
    }

    /** The IDs of a flag request. JSON {@code null} entries pass the schema's array checks, so reject them here. */
    public static List<UUID> toPolicyIds(List<UUID> policyIds) {
        if (policyIds.stream().anyMatch(Objects::isNull)) {
            throw new InvalidRequestException("policyIds must not contain null values.");
        }
        return List.copyOf(policyIds);
    }

    // ---- domain → response -----------------------------------------------------------------

    public static com.chubb.apac.policy.api.generated.model.Policy toDto(Policy policy) {
        return new com.chubb.apac.policy.api.generated.model.Policy(
                policy.id(),
                policy.policyNumber(),
                policy.policyholderName(),
                convert(policy.lineOfBusiness(), com.chubb.apac.policy.api.generated.model.LineOfBusiness.class),
                convert(policy.status(), com.chubb.apac.policy.api.generated.model.PolicyStatus.class),
                policy.premiumAmount(),
                convert(policy.currency(), com.chubb.apac.policy.api.generated.model.Currency.class),
                policy.effectiveDate(),
                policy.expiryDate(),
                convert(policy.region(), com.chubb.apac.policy.api.generated.model.Region.class),
                policy.underwriter(),
                policy.flaggedForReview(),
                toOffsetDateTime(policy.createdAt()),
                toOffsetDateTime(policy.updatedAt()));
    }

    public static PolicyPage toDto(PageResult<Policy> page) {
        return new PolicyPage(
                page.content().stream().map(PolicyApiMapper::toDto).toList(),
                page.page(),
                page.size(),
                page.totalElements(),
                page.totalPages());
    }

    public static FlagPoliciesResponse toDto(FlagResult result) {
        return new FlagPoliciesResponse(result.flaggedIds(), result.alreadyFlaggedIds(), result.notFoundIds());
    }

    public static com.chubb.apac.policy.api.generated.model.PolicySummary toDto(PolicySummary summary) {
        List<StatusCount> counts = Arrays.stream(PolicyStatus.values())
                .map(status -> new StatusCount(
                        convert(status, com.chubb.apac.policy.api.generated.model.PolicyStatus.class),
                        summary.countsByStatus().get(status)))
                .toList();
        List<com.chubb.apac.policy.api.generated.model.PremiumTotal> premiums = summary.premiumByLineOfBusiness().stream()
                .map(total -> new com.chubb.apac.policy.api.generated.model.PremiumTotal(
                        convert(total.lineOfBusiness(), com.chubb.apac.policy.api.generated.model.LineOfBusiness.class),
                        convert(total.currency(), com.chubb.apac.policy.api.generated.model.Currency.class),
                        total.total()))
                .toList();
        return new com.chubb.apac.policy.api.generated.model.PolicySummary(
                counts,
                premiums,
                new ExpiringSoon(summary.expiringSoon().withinDays(), summary.expiringSoon().count()),
                summary.flaggedCount(),
                toOffsetDateTime(summary.generatedAt()));
    }

    // ---- helpers ---------------------------------------------------------------------------

    static <T extends Enum<T>> T convert(Enum<?> source, Class<T> target) {
        return Enum.valueOf(target, source.name());
    }

    private static <T extends Enum<T>> Set<T> toDomainSet(List<? extends Enum<?>> values, Class<T> target) {
        return values == null ? Set.of() : values.stream().map(v -> convert(v, target)).collect(Collectors.toSet());
    }

    private static OffsetDateTime toOffsetDateTime(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
