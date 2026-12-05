package com.chubb.apac.policy.api.mapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.chubb.apac.policy.api.InvalidRequestException;
import com.chubb.apac.policy.domain.model.Currency;
import com.chubb.apac.policy.domain.model.LineOfBusiness;
import com.chubb.apac.policy.domain.model.Policy;
import com.chubb.apac.policy.domain.model.PolicyStatus;
import com.chubb.apac.policy.domain.model.Region;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class PolicyApiMapperTest {

    /** Contract enum ⇄ domain enum: same names, in both directions, so mapping by name can never fail. */
    @ParameterizedTest
    @MethodSource("enumPairs")
    void should_haveIdenticalValues_inContractAndDomainEnums(Class<? extends Enum<?>> contract,
                                                            Class<? extends Enum<?>> domain) {
        assertThat(names(contract)).containsExactlyElementsOf(names(domain));
    }

    static Stream<Arguments> enumPairs() {
        return Stream.of(
                Arguments.of(com.chubb.apac.policy.api.generated.model.PolicyStatus.class, PolicyStatus.class),
                Arguments.of(com.chubb.apac.policy.api.generated.model.LineOfBusiness.class, LineOfBusiness.class),
                Arguments.of(com.chubb.apac.policy.api.generated.model.Region.class, Region.class),
                Arguments.of(com.chubb.apac.policy.api.generated.model.Currency.class, Currency.class));
    }

    @Test
    void should_mapEveryPolicyField_withUtcTimestamps() {
        UUID id = UUID.randomUUID();
        Policy policy = new Policy(id, "POL-000123", "Haruto Sato", LineOfBusiness.A_AND_H, PolicyStatus.PENDING,
                new BigDecimal("1234.56"), Currency.JPY, LocalDate.of(2027, 1, 1), LocalDate.of(2028, 1, 1),
                Region.JAPAN, "Kenji Mori", true, Instant.parse("2026-12-01T01:02:03Z"),
                Instant.parse("2026-12-02T04:05:06Z"));

        var dto = PolicyApiMapper.toDto(policy);

        assertThat(dto.getId()).isEqualTo(id);
        assertThat(dto.getPolicyNumber()).isEqualTo("POL-000123");
        assertThat(dto.getPolicyholderName()).isEqualTo("Haruto Sato");
        assertThat(dto.getLineOfBusiness().name()).isEqualTo("A_AND_H");
        assertThat(dto.getStatus().name()).isEqualTo("PENDING");
        assertThat(dto.getPremiumAmount()).isEqualByComparingTo("1234.56");
        assertThat(dto.getCurrency().name()).isEqualTo("JPY");
        assertThat(dto.getEffectiveDate()).isEqualTo(LocalDate.of(2027, 1, 1));
        assertThat(dto.getExpiryDate()).isEqualTo(LocalDate.of(2028, 1, 1));
        assertThat(dto.getRegion().name()).isEqualTo("JAPAN");
        assertThat(dto.getUnderwriter()).isEqualTo("Kenji Mori");
        assertThat(dto.getFlaggedForReview()).isTrue();
        assertThat(dto.getCreatedAt()).isEqualTo(OffsetDateTime.of(2026, 12, 1, 1, 2, 3, 0, ZoneOffset.UTC));
        assertThat(dto.getUpdatedAt()).isEqualTo(OffsetDateTime.of(2026, 12, 2, 4, 5, 6, 0, ZoneOffset.UTC));
    }

    @Test
    void should_treatMissingListFiltersAsNoFilter() {
        var criteria = PolicyApiMapper.toCriteria(null, null, null, null, null, null, null, null);

        assertThat(criteria.statuses()).isEmpty();
        assertThat(criteria.linesOfBusiness()).isEmpty();
        assertThat(criteria.regions()).isEmpty();
    }

    @Test
    void should_rejectNullIds_in_flagRequest() {
        List<UUID> ids = new ArrayList<>();
        ids.add(UUID.randomUUID());
        ids.add(null);

        assertThatThrownBy(() -> PolicyApiMapper.toPolicyIds(ids)).isInstanceOf(InvalidRequestException.class);
    }

    private static List<String> names(Class<? extends Enum<?>> type) {
        return Arrays.stream(type.getEnumConstants()).map(Enum::name).toList();
    }
}
