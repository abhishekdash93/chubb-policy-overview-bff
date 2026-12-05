package com.chubb.apac.policy.infrastructure.messaging;

import static com.chubb.apac.policy.infrastructure.messaging.KafkaTestSupport.consumer;
import static com.chubb.apac.policy.infrastructure.messaging.KafkaTestSupport.insertPolicy;
import static com.chubb.apac.policy.infrastructure.messaging.KafkaTestSupport.pollInto;
import static com.chubb.apac.policy.infrastructure.messaging.KafkaTestSupport.withKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/** Flag over HTTP → one {@code PolicyFlaggedForReview} per newly flagged policy, none for the rest (A2, D11). */
class FlaggedEventIT extends AbstractMessagingIT {

    private final UUID newA = UUID.randomUUID();
    private final UUID newB = UUID.randomUUID();
    private final UUID alreadyFlagged = UUID.randomUUID();

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void insertOwnPolicies() {
        insertPolicy(jdbc, newA, "POL-997001", "ACTIVE", false);
        insertPolicy(jdbc, newB, "POL-997002", "PENDING", false);
        insertPolicy(jdbc, alreadyFlagged, "POL-997003", "ACTIVE", true);
    }

    @AfterEach
    void deleteOwnPolicies() {
        jdbc.update("DELETE FROM policy WHERE policy_number LIKE 'POL-997%'");
    }

    @Test
    void should_publishOneEventPerNewlyFlaggedPolicy_andNoneForAlreadyFlagged() throws Exception {
        try (KafkaConsumer<String, String> consumer = consumer(KAFKA.getBootstrapServers(), KafkaTopics.POLICY_FLAGGED)) {
            ResponseEntity<String> response = flag("it-flag-corr-1", newA, alreadyFlagged, newB);
            assertThat(response.getStatusCode().value()).isEqualTo(200);

            List<ConsumerRecord<String, String>> seen = new ArrayList<>();
            await().atMost(Duration.ofSeconds(30)).until(() -> {
                pollInto(consumer, seen);
                return !withKey(seen, newA).isEmpty() && !withKey(seen, newB).isEmpty();
            });
            // Keep reading a little longer: nothing may arrive for the already-flagged policy, and no repeats.
            await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(4))
                    .until(() -> withKey(pollInto(consumer, seen), alreadyFlagged).isEmpty());

            assertThat(withKey(seen, newA)).hasSize(1);
            assertThat(withKey(seen, newB)).hasSize(1);

            JsonNode event = objectMapper.readTree(withKey(seen, newA).getFirst().value());
            assertThat(UUID.fromString(event.get("eventId").asText())).isNotNull();
            assertThat(event.get("eventType").asText()).isEqualTo("PolicyFlaggedForReview");
            assertThat(event.get("schemaVersion").asInt()).isEqualTo(1);
            assertThat(Instant.parse(event.get("occurredAt").asText())).isBefore(Instant.now().plusSeconds(1));
            assertThat(event.get("correlationId").asText()).isEqualTo("it-flag-corr-1");
            assertThat(event.at("/payload/policyId").asText()).isEqualTo(newA.toString());
            assertThat(event.at("/payload/policyNumber").asText()).isEqualTo("POL-997001");
            assertThat(event.at("/payload/reason").asText()).isEqualTo("Premium looks high");
            assertThat(withKey(seen, newA).getFirst().headers().lastHeader("__TypeId__"))
                    .as("no Java type headers on the wire").isNull();
        }
    }

    private ResponseEntity<String> flag(String correlationId, UUID... ids) {
        String body = "{\"policyIds\":" + objectMapper.valueToTree(List.of(ids)) + ",\"reason\":\"Premium looks high\"}";
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Correlation-Id", correlationId);
        return rest.exchange("/api/v1/policies/flag", HttpMethod.PATCH, new HttpEntity<>(body, headers), String.class);
    }
}
