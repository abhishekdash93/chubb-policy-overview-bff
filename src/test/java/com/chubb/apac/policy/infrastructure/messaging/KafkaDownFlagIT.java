package com.chubb.apac.policy.infrastructure.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.chubb.apac.policy.AbstractIntegrationTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * D26: with no broker at all, flagging 100 policies still answers fast, because publishing runs after
 * commit on the bounded publisher. The first send fails within max.block.ms and the other 99 events are
 * logged as lost without being attempted (D11). Its own context: the shared PostgreSQL, but Kafka points
 * at a closed port (not the shared container), with topic creation and the consumer switched off.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.kafka.bootstrap-servers=localhost:1",
        "spring.kafka.admin.auto-create=false",
        "spring.kafka.listener.auto-startup=false"})
@ExtendWith(OutputCaptureExtension.class)
class KafkaDownFlagIT {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper objectMapper;

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", AbstractIntegrationTest.POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", AbstractIntegrationTest.POSTGRES::getUsername);
        registry.add("spring.datasource.password", AbstractIntegrationTest.POSTGRES::getPassword);
    }

    @AfterEach
    void deleteOwnPolicies() {
        jdbc.update("DELETE FROM policy WHERE policy_number LIKE 'POL-994%'");
    }

    @Test
    void should_answerWithin3Seconds_andLogEveryEventAsFailedOrLost_when_brokerIsDown(CapturedOutput output)
            throws Exception {
        List<UUID> ids = IntStream.range(0, 100).mapToObj(i -> UUID.randomUUID()).toList();
        for (int i = 0; i < ids.size(); i++) {
            KafkaTestSupport.insertPolicy(jdbc, ids.get(i), "POL-994%03d".formatted(i), "ACTIVE", false);
        }

        long start = System.nanoTime();
        ResponseEntity<String> response = flag(ids);
        Duration took = Duration.ofNanos(System.nanoTime() - start);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(took).isLessThan(Duration.ofSeconds(3));
        JsonNode body = objectMapper.readTree(response.getBody());
        assertThat(body.get("flaggedIds")).hasSize(100);

        await().atMost(Duration.ofSeconds(30)).until(() -> output.getOut().contains("publish failed eventId="));
        await().atMost(Duration.ofSeconds(10)).until(() -> countOccurrences(output.getOut(), "event lost, not sent") == 99);
        assertThat(output.getOut()).contains("policyId=" + ids.getFirst()).contains("policyId=" + ids.getLast());
    }

    private ResponseEntity<String> flag(List<UUID> ids) {
        String body = "{\"policyIds\":" + objectMapper.valueToTree(ids) + "}";
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return rest.exchange("/api/v1/policies/flag", HttpMethod.PATCH, new HttpEntity<>(body, headers), String.class);
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        for (int i = text.indexOf(needle); i >= 0; i = text.indexOf(needle, i + needle.length())) {
            count++;
        }
        return count;
    }
}
