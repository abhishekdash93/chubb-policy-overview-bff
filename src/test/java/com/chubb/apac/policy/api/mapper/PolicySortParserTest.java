package com.chubb.apac.policy.api.mapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.chubb.apac.policy.api.InvalidRequestException;
import com.chubb.apac.policy.domain.model.PolicySort;
import com.chubb.apac.policy.domain.model.PolicySortField;
import com.chubb.apac.policy.domain.model.SortDirection;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class PolicySortParserTest {

    @ParameterizedTest
    @CsvSource({
            "policyNumber,asc,         POLICY_NUMBER,     ASC",
            "policyholderName,desc,    POLICYHOLDER_NAME, DESC",
            "premiumAmount,desc,       PREMIUM_AMOUNT,    DESC",
            "effectiveDate,asc,        EFFECTIVE_DATE,    ASC",
            "expiryDate,asc,           EXPIRY_DATE,       ASC",
            "status,desc,              STATUS,            DESC"
    })
    void should_parseEveryWhitelistedField(String field, String direction, PolicySortField expectedField,
                                           SortDirection expectedDirection) {
        assertThat(PolicySortParser.parse(field + "," + direction))
                .isEqualTo(new PolicySort(expectedField, expectedDirection));
    }

    @ParameterizedTest
    @NullAndEmptySource
    void should_useDefault_when_absent(String sort) {
        assertThat(PolicySortParser.parse(sort)).isEqualTo(PolicySort.DEFAULT);
    }

    @ParameterizedTest
    @ValueSource(strings = {"underwriter,asc", "id,asc", "PremiumAmount,asc", "premium_amount,asc"})
    void should_reject_when_fieldNotWhitelisted(String sort) {
        assertThatThrownBy(() -> PolicySortParser.parse(sort))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageStartingWith("Unknown sort field")
                .hasMessageEndingWith(
                        "Allowed: policyNumber, policyholderName, premiumAmount, effectiveDate, expiryDate, status.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"premiumAmount", "premiumAmount,up", "premiumAmount,asc,id", "premiumAmount,ASC"})
    void should_reject_when_shapeInvalid(String sort) {
        assertThatThrownBy(() -> PolicySortParser.parse(sort)).isInstanceOf(InvalidRequestException.class);
    }
}
