package com.chubb.apac.policy.api.mapper;

import com.chubb.apac.policy.api.InvalidRequestException;
import com.chubb.apac.policy.domain.model.PolicySort;
import com.chubb.apac.policy.domain.model.PolicySortField;
import com.chubb.apac.policy.domain.model.SortDirection;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Parses the {@code sort} query parameter, {@code field,direction} (D9). The contract's pattern has
 * already checked the shape; this checks the field against the whitelist.
 */
public final class PolicySortParser {

    private static final Map<String, PolicySortField> FIELDS = Map.of(
            "policyNumber", PolicySortField.POLICY_NUMBER,
            "policyholderName", PolicySortField.POLICYHOLDER_NAME,
            "premiumAmount", PolicySortField.PREMIUM_AMOUNT,
            "effectiveDate", PolicySortField.EFFECTIVE_DATE,
            "expiryDate", PolicySortField.EXPIRY_DATE,
            "status", PolicySortField.STATUS);

    /** API names in the order the contract documents them, for error messages. */
    private static final String ALLOWED = Arrays.stream(PolicySortField.values())
            .map(field -> FIELDS.entrySet().stream().filter(e -> e.getValue() == field)
                    .map(Map.Entry::getKey).findFirst().orElseThrow())
            .collect(Collectors.joining(", "));

    private static final Map<String, SortDirection> DIRECTIONS = Arrays.stream(SortDirection.values())
            .collect(Collectors.toMap(d -> d.name().toLowerCase(Locale.ROOT), Function.identity()));

    private PolicySortParser() {
    }

    public static PolicySort parse(String sort) {
        if (sort == null || sort.isBlank()) {
            return PolicySort.DEFAULT;
        }
        String[] parts = sort.split(",", -1);
        if (parts.length != 2 || !DIRECTIONS.containsKey(parts[1])) {
            throw new InvalidRequestException(
                    "Invalid sort '%s'. Use field,direction with direction asc or desc.".formatted(sort));
        }
        PolicySortField field = FIELDS.get(parts[0]);
        if (field == null) {
            throw new InvalidRequestException(
                    "Unknown sort field '%s'. Allowed: %s.".formatted(parts[0], ALLOWED));
        }
        return new PolicySort(field, DIRECTIONS.get(parts[1]));
    }
}
