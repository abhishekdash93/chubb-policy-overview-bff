package com.chubb.apac.policy.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.chubb.apac.policy.domain.exception.DuplicatePolicyIdsException;
import com.chubb.apac.policy.domain.exception.PolicyNotFoundException;
import com.chubb.apac.policy.domain.model.Currency;
import com.chubb.apac.policy.domain.model.FlagResult;
import com.chubb.apac.policy.domain.model.LineOfBusiness;
import com.chubb.apac.policy.domain.model.PageQuery;
import com.chubb.apac.policy.domain.model.PageResult;
import com.chubb.apac.policy.domain.model.Policy;
import com.chubb.apac.policy.domain.model.PolicySearchCriteria;
import com.chubb.apac.policy.domain.model.PolicySort;
import com.chubb.apac.policy.domain.model.PolicySortField;
import com.chubb.apac.policy.domain.model.PolicyStatus;
import com.chubb.apac.policy.domain.model.PolicySummary;
import com.chubb.apac.policy.domain.model.Region;
import com.chubb.apac.policy.domain.model.SortDirection;
import com.chubb.apac.policy.service.PolicyFlaggingService;
import com.chubb.apac.policy.service.PolicyQueryService;
import com.chubb.apac.policy.service.PolicySummaryService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Web slice: contract validation, status codes and the problem body shape. Services are mocked. */
@WebMvcTest(PolicyController.class)
class PolicyControllerTest {

    private static final String POLICIES = "/api/v1/policies";
    private static final UUID ID = UUID.fromString("3f1c2a9e-7b4d-4c1e-9a2f-5d8e6b7c1a01");
    private static final UUID ID_2 = UUID.fromString("3f1c2a9e-7b4d-4c1e-9a2f-5d8e6b7c1a02");
    private static final MediaType PROBLEM_JSON = MediaType.APPLICATION_PROBLEM_JSON;

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private PolicyQueryService queryService;

    @MockitoBean
    private PolicyFlaggingService flaggingService;

    @MockitoBean
    private PolicySummaryService summaryService;

    @Nested
    class ListPolicies {

        @Test
        void should_useContractDefaults_when_noParameters() throws Exception {
            when(queryService.search(any(), any())).thenReturn(new PageResult<>(List.of(policy()), 0, 20, 1, 1));

            mvc.perform(get(POLICIES))
                    .andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                    .andExpect(jsonPath("$.content", hasSize(1)))
                    .andExpect(jsonPath("$.content[0].policyNumber").value("POL-004217"))
                    .andExpect(jsonPath("$.content[0].premiumAmount").value(125000.50))
                    .andExpect(jsonPath("$.content[0].createdAt").value("2025-02-14T03:21:07Z"))
                    .andExpect(jsonPath("$.content[0].version").doesNotExist())
                    .andExpect(jsonPath("$.totalElements").value(1));

            verify(queryService).search(PolicySearchCriteria.NONE, new PageQuery(0, 20, PolicySort.DEFAULT));
        }

        @Test
        void should_mapEveryFilter_and_repeatedValues_toCriteria() throws Exception {
            when(queryService.search(any(), any())).thenReturn(new PageResult<>(List.of(), 2, 50, 0, 0));

            mvc.perform(get(POLICIES)
                            .param("page", "2").param("size", "50").param("sort", "premiumAmount,asc")
                            .param("status", "ACTIVE", "PENDING").param("lineOfBusiness", "A_AND_H")
                            .param("region", "JAPAN", "THAILAND")
                            .param("effectiveDateFrom", "2025-01-01").param("effectiveDateTo", "2025-12-31")
                            .param("q", "tan").param("flagged", "true").param("expiringWithinDays", "30"))
                    .andExpect(status().isOk());

            var criteria = ArgumentCaptor.forClass(PolicySearchCriteria.class);
            verify(queryService).search(criteria.capture(),
                    eq(new PageQuery(2, 50, new PolicySort(PolicySortField.PREMIUM_AMOUNT, SortDirection.ASC))));
            assertThat(criteria.getValue()).isEqualTo(new PolicySearchCriteria(
                    Set.of(PolicyStatus.ACTIVE, PolicyStatus.PENDING), Set.of(LineOfBusiness.A_AND_H),
                    Set.of(Region.JAPAN, Region.THAILAND), LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31),
                    "tan", true, 30));
        }

        @Test
        void should_return400WithFieldErrors_when_parametersOutOfRange() throws Exception {
            expectValidationProblem(mvc.perform(get(POLICIES).param("size", "101").param("page", "-1")))
                    .andExpect(jsonPath("$.instance").value(POLICIES))
                    .andExpect(jsonPath("$.errors", hasSize(2)))
                    .andExpect(jsonPath("$.errors[0].field").value("page"))
                    .andExpect(jsonPath("$.errors[1].field").value("size"))
                    .andExpect(jsonPath("$.errors[1].message").value("must be less than or equal to 100"));
            verifyNoInteractions(queryService);
        }

        @Test
        void should_return400_when_searchTextTooShort() throws Exception {
            expectValidationProblem(mvc.perform(get(POLICIES).param("q", "a")))
                    .andExpect(jsonPath("$.errors[0].field").value("q"));
        }

        @Test
        void should_return400_when_sortFieldNotWhitelisted() throws Exception {
            expectProblem(mvc.perform(get(POLICIES).param("sort", "underwriter,asc")), 400)
                    .andExpect(jsonPath("$.detail").value(containsString("Unknown sort field 'underwriter'")))
                    .andExpect(jsonPath("$.detail").value(containsString("premiumAmount")));
        }

        @Test
        void should_return400_when_sortHasNoDirection() throws Exception {
            expectValidationProblem(mvc.perform(get(POLICIES).param("sort", "premiumAmount")))
                    .andExpect(jsonPath("$.errors[0].field").value("sort"));
        }

        @Test
        void should_return400ListingAllowedValues_when_enumValueUnknown() throws Exception {
            expectProblem(mvc.perform(get(POLICIES).param("status", "ACTIVE", "LAPSED")), 400)
                    .andExpect(jsonPath("$.detail").value(
                            "Parameter 'status' must be one of ACTIVE, EXPIRED, PENDING, CANCELLED."));
        }

        @Test
        void should_return400_when_dateMalformed() throws Exception {
            expectProblem(mvc.perform(get(POLICIES).param("effectiveDateFrom", "01/02/2025")), 400)
                    .andExpect(jsonPath("$.detail").value(
                            "Parameter 'effectiveDateFrom' must be a date in the format YYYY-MM-DD."));
        }

        @Test
        void should_return400_when_effectiveDateFromAfterTo() throws Exception {
            expectProblem(mvc.perform(get(POLICIES)
                    .param("effectiveDateFrom", "2025-06-01").param("effectiveDateTo", "2025-01-01")), 400)
                    .andExpect(jsonPath("$.detail").value(
                            "effectiveDateFrom (2025-06-01) must not be after effectiveDateTo (2025-01-01)."));
            verifyNoInteractions(queryService);
        }
    }

    @Nested
    class GetPolicyById {

        @Test
        void should_return200_when_policyExists() throws Exception {
            when(queryService.getById(ID)).thenReturn(policy());

            mvc.perform(get(POLICIES + "/" + ID))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(ID.toString()))
                    .andExpect(jsonPath("$.lineOfBusiness").value("PROPERTY"))
                    .andExpect(jsonPath("$.effectiveDate").value("2025-03-01"));
        }

        @Test
        void should_return404Problem_when_policyDoesNotExist() throws Exception {
            when(queryService.getById(ID)).thenThrow(new PolicyNotFoundException(ID));

            expectProblem(mvc.perform(get(POLICIES + "/" + ID)), 404)
                    .andExpect(jsonPath("$.title").value("Not Found"))
                    .andExpect(jsonPath("$.detail").value("Policy " + ID + " was not found."))
                    .andExpect(jsonPath("$.instance").value(POLICIES + "/" + ID));
        }

        @Test
        void should_return400_when_idIsNotAUuid() throws Exception {
            expectProblem(mvc.perform(get(POLICIES + "/not-a-uuid")), 400)
                    .andExpect(jsonPath("$.detail").value("Parameter 'id' must be a UUID."));
        }
    }

    @Nested
    class FlagPolicies {

        @Test
        void should_returnThreeLists_when_flagged() throws Exception {
            when(flaggingService.flag(List.of(ID, ID_2), "Premium looks high")).thenReturn(new FlagResult(List.of(ID), List.of(ID_2), List.of()));

            mvc.perform(flag("{\"policyIds\":[\"%s\",\"%s\"],\"reason\":\"Premium looks high\"}".formatted(ID, ID_2)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.flaggedIds[0]").value(ID.toString()))
                    .andExpect(jsonPath("$.alreadyFlaggedIds[0]").value(ID_2.toString()))
                    .andExpect(jsonPath("$.notFoundIds", hasSize(0)));
        }

        @Test
        void should_return400ListingDuplicates_when_idsRepeat() throws Exception {
            when(flaggingService.flag(anyList(), any())).thenThrow(new DuplicatePolicyIdsException(Set.of(ID)));

            expectProblem(mvc.perform(flag("{\"policyIds\":[\"%s\",\"%s\"]}".formatted(ID, ID))), 400)
                    .andExpect(jsonPath("$.detail").value("policyIds contains duplicates: " + ID));
        }

        @Test
        void should_return400_when_policyIdsEmpty() throws Exception {
            expectValidationProblem(mvc.perform(flag("{\"policyIds\":[]}")))
                    .andExpect(jsonPath("$.errors[0].field").value("policyIds"));
            verifyNoInteractions(flaggingService);
        }

        @Test
        void should_return400_when_moreThan100Ids() throws Exception {
            String ids = String.join(",", java.util.stream.Stream.generate(() -> "\"" + UUID.randomUUID() + "\"")
                    .limit(101).toList());

            expectValidationProblem(mvc.perform(flag("{\"policyIds\":[" + ids + "]}")))
                    .andExpect(jsonPath("$.errors[0].field").value("policyIds"));
        }

        @Test
        void should_return400_when_reasonTooLong() throws Exception {
            expectValidationProblem(mvc.perform(flag(
                    "{\"policyIds\":[\"%s\"],\"reason\":\"%s\"}".formatted(ID, "x".repeat(501)))))
                    .andExpect(jsonPath("$.errors[0].field").value("reason"));
        }

        @Test
        void should_return400WithoutEchoingInput_when_jsonMalformedOrIdInvalid() throws Exception {
            for (String body : List.of("{\"policyIds\":[", "{\"policyIds\":[\"secret-not-a-uuid\"]}", "")) {
                expectProblem(mvc.perform(flag(body)), 400)
                        .andExpect(jsonPath("$.detail").value(
                                "Request body is missing or is not valid JSON for this operation."))
                        .andExpect(content().string(not(containsString("secret-not-a-uuid"))));
            }
            verifyNoInteractions(flaggingService);
        }

        @Test
        void should_return400_when_idListContainsNull() throws Exception {
            expectProblem(mvc.perform(flag("{\"policyIds\":[null]}")), 400)
                    .andExpect(jsonPath("$.detail").value("policyIds must not contain null values."));
            verifyNoInteractions(flaggingService);
        }

        private org.springframework.test.web.servlet.RequestBuilder flag(String body) {
            return patch(POLICIES + "/flag").contentType(MediaType.APPLICATION_JSON).content(body);
        }
    }

    @Nested
    class Summary {

        @Test
        void should_returnEveryStatus_andDefaultWindowOf30Days() throws Exception {
            when(summaryService.getSummary(30)).thenReturn(new PolicySummary(
                    Map.of(PolicyStatus.ACTIVE, 136L),
                    List.of(new PolicySummary.PremiumTotal(LineOfBusiness.MARINE, Currency.USD, new BigDecimal("1000.00"))),
                    new PolicySummary.ExpiringSoon(30, 21), 12, Instant.parse("2026-12-05T08:30:00Z")));

            mvc.perform(get(POLICIES + "/summary"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.countsByStatus", hasSize(4)))
                    .andExpect(jsonPath("$.countsByStatus[0].status").value("ACTIVE"))
                    .andExpect(jsonPath("$.countsByStatus[0].count").value(136))
                    .andExpect(jsonPath("$.countsByStatus[1].count").value(0))
                    .andExpect(jsonPath("$.premiumByLineOfBusiness[0].currency").value("USD"))
                    .andExpect(jsonPath("$.expiringSoon.withinDays").value(30))
                    .andExpect(jsonPath("$.expiringSoon.count").value(21))
                    .andExpect(jsonPath("$.flaggedCount").value(12))
                    .andExpect(jsonPath("$.generatedAt").value("2026-12-05T08:30:00Z"));
        }

        @Test
        void should_return400_when_windowOutOfRange() throws Exception {
            expectValidationProblem(mvc.perform(get(POLICIES + "/summary").param("expiringWithinDays", "0")))
                    .andExpect(jsonPath("$.errors[0].field").value("expiringWithinDays"));
            expectValidationProblem(mvc.perform(get(POLICIES + "/summary").param("expiringWithinDays", "366")));
            verifyNoInteractions(summaryService);
        }
    }

    @Nested
    class CrossCutting {

        @Test
        void should_echoCallersCorrelationId_inHeaderAndProblem() throws Exception {
            when(queryService.getById(ID)).thenThrow(new PolicyNotFoundException(ID));

            mvc.perform(get(POLICIES + "/" + ID).header("X-Correlation-Id", "dash-req-42"))
                    .andExpect(header().string("X-Correlation-Id", "dash-req-42"))
                    .andExpect(jsonPath("$.correlationId").value("dash-req-42"));
        }

        @Test
        void should_generateCorrelationId_when_noneOrUnsafeGiven() throws Exception {
            when(queryService.getById(ID)).thenReturn(policy());

            for (String unsafe : new String[] {null, "has space", "x".repeat(65)}) {
                var request = get(POLICIES + "/" + ID);
                if (unsafe != null) {
                    request.header("X-Correlation-Id", unsafe);
                }
                mvc.perform(request).andExpect(header().string("X-Correlation-Id",
                        matchesPattern("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")));
            }
        }

        @Test
        void should_return500WithoutInternals_when_unexpectedError() throws Exception {
            when(queryService.getById(ID)).thenThrow(new IllegalStateException("db password is hunter2"));

            expectProblem(mvc.perform(get(POLICIES + "/" + ID)), 500)
                    .andExpect(jsonPath("$.title").value("Internal Server Error"))
                    .andExpect(jsonPath("$.detail").value(
                            "An unexpected error occurred. Quote the correlationId when reporting it."))
                    .andExpect(content().string(not(containsString("hunter2"))))
                    .andExpect(content().string(not(containsString("IllegalStateException"))));
        }

        @Test
        void should_returnProblemWithCorrelationId_when_methodNotAllowed() throws Exception {
            expectProblem(mvc.perform(patch(POLICIES + "/" + ID)), 405);
        }

        @Test
        void should_return415Problem_when_flagBodyIsNotJson() throws Exception {
            expectProblem(mvc.perform(patch(POLICIES + "/flag").contentType(MediaType.TEXT_PLAIN).content("x")), 415);
            verifyNoInteractions(flaggingService);
        }

        @Test
        void should_return400WithTypeHint_when_numberOrBooleanMalformed() throws Exception {
            expectProblem(mvc.perform(get(POLICIES).param("page", "abc")), 400)
                    .andExpect(jsonPath("$.detail").value("Parameter 'page' must be a number."));
            expectProblem(mvc.perform(get(POLICIES).param("flagged", "maybe")), 400)
                    .andExpect(jsonPath("$.detail").value("Parameter 'flagged' must be true or false."));
        }
    }

    // ---- helpers ---------------------------------------------------------------------------

    private static ResultActions expectProblem(ResultActions result, int status) throws Exception {
        return result
                .andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("about:blank"))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.title").exists())
                .andExpect(jsonPath("$.detail").exists())
                .andExpect(jsonPath("$.instance").exists())
                .andExpect(jsonPath("$.correlationId").isNotEmpty())
                .andExpect(jsonPath("$.trace").doesNotExist());
    }

    private static ResultActions expectValidationProblem(ResultActions result) throws Exception {
        return expectProblem(result, 400)
                .andExpect(jsonPath("$.detail").value(GlobalExceptionHandler.VALIDATION_FAILED))
                .andExpect(jsonPath("$.errors").isArray());
    }

    private static Policy policy() {
        return new Policy(ID, "POL-004217", "Tan Wei Ming", LineOfBusiness.PROPERTY, PolicyStatus.ACTIVE,
                new BigDecimal("125000.50"), Currency.SGD, LocalDate.of(2025, 3, 1), LocalDate.of(2026, 3, 1),
                Region.SINGAPORE, "Priya Nair", false, Instant.parse("2025-02-14T03:21:07Z"),
                Instant.parse("2025-02-14T03:21:07Z"));
    }
}
