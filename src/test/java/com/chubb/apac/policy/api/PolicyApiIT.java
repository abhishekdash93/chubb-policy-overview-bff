package com.chubb.apac.policy.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.chubb.apac.policy.AbstractIntegrationTest;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * End to end over real HTTP: controller → service → JPA → the seeded PostgreSQL. Expected values
 * always come from direct SQL on the same database, never from hard-coded seed numbers, so the test
 * stays correct whatever the seed contains. Filter edge cases are covered in depth by
 * {@code PolicyPersistenceAdapterIT}; here each filter gets one case to prove the HTTP wiring.
 */
class PolicyApiIT extends AbstractIntegrationTest {

    private static final String POLICIES = "/api/v1/policies";
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @Nested
    class ListPolicies {

        @Test
        void should_returnFirstPageOf20_sortedByEffectiveDateDesc_when_noParameters() {
            JsonNode page = getOk(POLICIES);

            assertThat(page.get("page").asInt()).isZero();
            assertThat(page.get("size").asInt()).isEqualTo(20);
            assertThat(page.get("totalElements").asLong()).isEqualTo(count("SELECT COUNT(*) FROM policy"));
            assertThat(page.get("content")).hasSize(20);
            assertThat(dates(page, "effectiveDate")).isSortedAccordingTo((a, b) -> b.compareTo(a));
        }

        @Test
        void should_matchSql_when_filteringByMultipleStatusesAndRegions() {
            JsonNode page = getOk(POLICIES + "?status=ACTIVE&status=PENDING&region=JAPAN&region=THAILAND&size=100");

            assertThat(page.get("totalElements").asLong()).isEqualTo(count(
                    "SELECT COUNT(*) FROM policy WHERE status IN ('ACTIVE','PENDING') AND region IN ('JAPAN','THAILAND')"));
            assertThat(page.get("content")).allSatisfy(p -> {
                assertThat(p.get("status").asText()).isIn("ACTIVE", "PENDING");
                assertThat(p.get("region").asText()).isIn("JAPAN", "THAILAND");
            });
        }

        @Test
        void should_matchSql_when_filteringByLineOfBusiness() {
            JsonNode page = getOk(POLICIES + "?lineOfBusiness=MARINE&size=100");

            assertThat(page.get("totalElements").asLong())
                    .isEqualTo(count("SELECT COUNT(*) FROM policy WHERE line_of_business = 'MARINE'"));
            assertThat(page.get("content")).allSatisfy(p -> assertThat(p.get("lineOfBusiness").asText()).isEqualTo("MARINE"));
        }

        @Test
        void should_includeBothEnds_when_filteringByEffectiveDateRange() {
            LocalDate from = sqlDate("SELECT CURRENT_DATE - 180");
            LocalDate to = sqlDate("SELECT CURRENT_DATE - 30");

            JsonNode page = getOk(POLICIES + "?effectiveDateFrom=" + from + "&effectiveDateTo=" + to + "&size=100");

            assertThat(page.get("totalElements").asLong()).isEqualTo(count(
                    "SELECT COUNT(*) FROM policy WHERE effective_date BETWEEN CURRENT_DATE - 180 AND CURRENT_DATE - 30"));
            assertThat(dates(page, "effectiveDate")).allSatisfy(d -> assertThat(d).isBetween(from, to));
        }

        @Test
        void should_searchNameNumberAndUnderwriterCaseInsensitively_when_qGiven() {
            JsonNode page = getOk(POLICIES + "?q=TAN WEI&size=100"); // TestRestTemplate encodes the space

            assertThat(page.get("totalElements").asLong()).isPositive().isEqualTo(count("""
                    SELECT COUNT(*) FROM policy WHERE lower(policy_number) LIKE '%tan wei%'
                       OR lower(policyholder_name) LIKE '%tan wei%' OR lower(underwriter) LIKE '%tan wei%'"""));
        }

        @Test
        void should_returnOnlyFlaggedPolicies_when_flaggedTrue() {
            JsonNode page = getOk(POLICIES + "?flagged=true&size=100");

            assertThat(page.get("totalElements").asLong())
                    .isEqualTo(count("SELECT COUNT(*) FROM policy WHERE flagged_for_review"));
            assertThat(page.get("content")).allSatisfy(p -> assertThat(p.get("flaggedForReview").asBoolean()).isTrue());
        }

        @Test
        void should_returnSameCountAsSummary_when_filteringExpiringWithinDays() {
            JsonNode page = getOk(POLICIES + "?expiringWithinDays=30&size=100");
            JsonNode summary = getOk(POLICIES + "/summary?expiringWithinDays=30");

            assertThat(page.get("totalElements").asLong())
                    .isPositive()
                    .isEqualTo(summary.get("expiringSoon").get("count").asLong());
            assertThat(page.get("content")).allSatisfy(p -> assertThat(p.get("status").asText()).isEqualTo("ACTIVE"));
        }

        @Test
        void should_orderByRequestedField_when_sortGiven() {
            JsonNode page = getOk(POLICIES + "?sort=premiumAmount,asc&size=100");

            List<BigDecimal> premiums = values(page, "premiumAmount").stream().map(JsonNode::decimalValue).toList();
            assertThat(premiums).isSorted();
            assertThat(premiums.getFirst()).isEqualByComparingTo(
                    jdbc.queryForObject("SELECT MIN(premium_amount) FROM policy", BigDecimal.class));
        }

        @Test
        void should_returnPartialLastPage_and_emptyPageBeyondIt() {
            long total = count("SELECT COUNT(*) FROM policy");
            int size = 7;
            int lastPage = (int) ((total - 1) / size);

            JsonNode last = getOk(POLICIES + "?size=" + size + "&page=" + lastPage);
            JsonNode beyond = getOk(POLICIES + "?size=" + size + "&page=" + (lastPage + 1));

            assertThat(last.get("totalPages").asInt()).isEqualTo(lastPage + 1);
            assertThat(last.get("content")).hasSize((int) (total - (long) lastPage * size));
            assertThat(beyond.get("content")).isEmpty();
            assertThat(beyond.get("totalElements").asLong()).isEqualTo(total);
        }

        @Test
        void should_neverRepeatOrSkipRows_when_pagingWithDefaultSort() {
            List<String> seen = new ArrayList<>();
            int totalPages;
            int page = 0;
            do {
                JsonNode body = getOk(POLICIES + "?size=9&page=" + page++);
                totalPages = body.get("totalPages").asInt();
                values(body, "id").forEach(id -> seen.add(id.asText()));
            } while (page < totalPages);

            assertThat(seen).doesNotHaveDuplicates().hasSize((int) count("SELECT COUNT(*) FROM policy"));
        }
    }

    @Nested
    class GetPolicyById {

        @Test
        void should_return200WithSqlValues_when_policyExists() {
            Map<String, Object> row = jdbc.queryForMap(
                    "SELECT * FROM policy WHERE policy_number = (SELECT MIN(policy_number) FROM policy)");

            JsonNode policy = getOk(POLICIES + "/" + row.get("id"));

            assertThat(policy.get("policyNumber").asText()).isEqualTo(row.get("policy_number"));
            assertThat(policy.get("policyholderName").asText()).isEqualTo(row.get("policyholder_name"));
            assertThat(policy.get("premiumAmount").decimalValue()).isEqualByComparingTo((BigDecimal) row.get("premium_amount"));
            assertThat(policy.get("effectiveDate").asText()).isEqualTo(row.get("effective_date").toString());
            assertThat(policy.has("version")).as("version is technical, never exposed (D16)").isFalse();
        }

        @Test
        void should_return404_when_policyDoesNotExist() {
            UUID unknown = UUID.randomUUID();

            ResponseEntity<String> response = rest.getForEntity(POLICIES + "/" + unknown, String.class);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
            JsonNode problem = json(response);
            assertThat(problem.get("detail").asText()).isEqualTo("Policy " + unknown + " was not found.");
            assertThat(problem.get("correlationId").asText())
                    .isEqualTo(response.getHeaders().getFirst("X-Correlation-Id"));
        }
    }

    /**
     * Flagging changes data, and the server commits on its own thread, so a test transaction can't roll
     * it back. These tests therefore flag only policies they insert themselves and delete afterwards;
     * the shared seed (12 flagged, asserted elsewhere) is never touched.
     */
    @Nested
    class FlagPolicies {

        private final UUID unflaggedA = UUID.randomUUID();
        private final UUID unflaggedB = UUID.randomUUID();
        private final UUID alreadyFlagged = UUID.randomUUID();

        @BeforeEach
        void insertOwnPolicies() {
            insert(unflaggedA, "POL-999001", false);
            insert(unflaggedB, "POL-999002", false);
            insert(alreadyFlagged, "POL-999003", true);
        }

        @AfterEach
        void deleteOwnPolicies() {
            jdbc.update("DELETE FROM policy WHERE policy_number LIKE 'POL-999%'");
        }

        @Test
        void should_classifyEachId_and_bumpVersionOnlyForNewlyFlagged_when_mixedRequest() {
            UUID unknown = UUID.randomUUID();

            ResponseEntity<String> response = flag(unflaggedA, alreadyFlagged, unknown, unflaggedB);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            JsonNode body = json(response);
            assertThat(texts(body.get("flaggedIds"))).containsExactly(unflaggedA.toString(), unflaggedB.toString());
            assertThat(texts(body.get("alreadyFlaggedIds"))).containsExactly(alreadyFlagged.toString());
            assertThat(texts(body.get("notFoundIds"))).containsExactly(unknown.toString());
            assertThat(versionOf(unflaggedA)).isEqualTo(1);
            assertThat(versionOf(unflaggedB)).isEqualTo(1);
            assertThat(versionOf(alreadyFlagged)).isZero();
            assertThat(jdbc.queryForObject("SELECT flagged_for_review FROM policy WHERE id = ?", Boolean.class, unflaggedA))
                    .isTrue();
        }

        @Test
        void should_reportAlreadyFlagged_and_keepVersion_when_flaggedTwice() {
            flag(unflaggedA);

            JsonNode second = json(flag(unflaggedA));

            assertThat(second.get("flaggedIds")).isEmpty();
            assertThat(texts(second.get("alreadyFlaggedIds"))).containsExactly(unflaggedA.toString());
            assertThat(versionOf(unflaggedA)).isEqualTo(1);
        }

        @Test
        void should_return400_and_changeNothing_when_idsAreDuplicated() {
            ResponseEntity<String> response = flag(unflaggedA, unflaggedB, unflaggedA);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(json(response).get("detail").asText()).isEqualTo("policyIds contains duplicates: " + unflaggedA);
            assertThat(versionOf(unflaggedA)).isZero();
            assertThat(versionOf(unflaggedB)).isZero();
        }

        private ResponseEntity<String> flag(UUID... ids) {
            String body = "{\"policyIds\":[" + String.join(",",
                    java.util.Arrays.stream(ids).map(id -> "\"" + id + "\"").toList()) + "]}";
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            return rest.exchange(POLICIES + "/flag", HttpMethod.PATCH, new HttpEntity<>(body, headers), String.class);
        }

        private void insert(UUID id, String policyNumber, boolean flagged) {
            jdbc.update("""
                    INSERT INTO policy (id, policy_number, policyholder_name, line_of_business, status, premium_amount,
                        currency, effective_date, expiry_date, region, underwriter, flagged_for_review, created_at, updated_at)
                    VALUES (?, ?, 'Flag Test Holder', 'PROPERTY', 'ACTIVE', 5000.00, 'SGD',
                        CURRENT_DATE - 10, CURRENT_DATE + 355, 'SINGAPORE', 'Test Underwriter', ?,
                        CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)""", id, policyNumber, flagged);
        }

        private long versionOf(UUID id) {
            return jdbc.queryForObject("SELECT version FROM policy WHERE id = ?", Long.class, id);
        }
    }

    @Nested
    class Summary {

        @Test
        void should_matchDirectSqlAggregates() {
            JsonNode summary = getOk(POLICIES + "/summary");

            Map<String, Long> expectedByStatus = new HashMap<>(Map.of("ACTIVE", 0L, "EXPIRED", 0L, "PENDING", 0L, "CANCELLED", 0L));
            jdbc.query("SELECT status, COUNT(*) AS n FROM policy GROUP BY status",
                    rs -> { expectedByStatus.put(rs.getString("status"), rs.getLong("n")); });
            Map<String, Long> actualByStatus = new HashMap<>();
            summary.get("countsByStatus").forEach(c -> actualByStatus.put(c.get("status").asText(), c.get("count").asLong()));
            assertThat(actualByStatus).isEqualTo(expectedByStatus);

            Map<String, BigDecimal> expectedPremiums = new HashMap<>();
            jdbc.query("SELECT line_of_business, currency, SUM(premium_amount) AS total FROM policy GROUP BY line_of_business, currency",
                    rs -> { expectedPremiums.put(rs.getString(1) + "/" + rs.getString(2), rs.getBigDecimal(3)); });
            assertThat(summary.get("premiumByLineOfBusiness")).hasSize(expectedPremiums.size()).allSatisfy(t ->
                    assertThat(t.get("total").decimalValue()).isEqualByComparingTo(
                            expectedPremiums.get(t.get("lineOfBusiness").asText() + "/" + t.get("currency").asText())));

            assertThat(summary.get("flaggedCount").asLong())
                    .isEqualTo(count("SELECT COUNT(*) FROM policy WHERE flagged_for_review"));
            assertThat(summary.get("expiringSoon").get("withinDays").asInt()).isEqualTo(30);
            assertThat(summary.get("expiringSoon").get("count").asLong()).isEqualTo(count(
                    "SELECT COUNT(*) FROM policy WHERE status = 'ACTIVE' AND expiry_date BETWEEN CURRENT_DATE AND CURRENT_DATE + 30"));
        }
    }

    // ---- helpers ---------------------------------------------------------------------------

    private JsonNode getOk(String url) {
        ResponseEntity<String> response = rest.getForEntity(url, String.class);
        assertThat(response.getStatusCode()).as("GET %s: %s", url, response.getBody()).isEqualTo(HttpStatus.OK);
        return json(response);
    }

    private static JsonNode json(ResponseEntity<String> response) {
        try {
            return JSON.readTree(response.getBody());
        } catch (Exception e) {
            throw new AssertionError("Response is not JSON: " + response.getBody(), e);
        }
    }

    private static List<JsonNode> values(JsonNode page, String field) {
        return StreamSupport.stream(page.get("content").spliterator(), false).map(p -> p.get(field)).toList();
    }

    private static List<LocalDate> dates(JsonNode page, String field) {
        return values(page, field).stream().map(d -> LocalDate.parse(d.asText())).toList();
    }

    private static List<String> texts(JsonNode array) {
        return StreamSupport.stream(array.spliterator(), false).map(JsonNode::asText).toList();
    }

    private LocalDate sqlDate(String sql) {
        return jdbc.queryForObject(sql, LocalDate.class);
    }

    private long count(String sql) {
        Long value = jdbc.queryForObject(sql, Long.class);
        return value == null ? 0 : value;
    }
}
