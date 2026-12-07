package com.chubb.apac.policy.infrastructure.persistence;

import com.chubb.apac.policy.domain.model.Policy;

/** Hand-written entity → domain mapping (D14). The version column stays in the infrastructure. */
final class PolicyEntityMapper {

    private PolicyEntityMapper() {
    }

    static Policy toDomain(PolicyEntity entity) {
        return new Policy(
                entity.getId(),
                entity.getPolicyNumber(),
                entity.getPolicyholderName(),
                entity.getLineOfBusiness(),
                entity.getStatus(),
                entity.getPremiumAmount(),
                entity.getCurrency(),
                entity.getEffectiveDate(),
                entity.getExpiryDate(),
                entity.getRegion(),
                entity.getUnderwriter(),
                entity.isFlaggedForReview(),
                entity.getCreatedAt(),
                entity.getUpdatedAt());
    }
}
