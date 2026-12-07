package com.chubb.apac.policy.infrastructure.messaging;

import static com.chubb.apac.policy.infrastructure.messaging.KafkaTestSupport.consumer;
import static com.chubb.apac.policy.infrastructure.messaging.KafkaTestSupport.header;
import static com.chubb.apac.policy.infrastructure.messaging.KafkaTestSupport.insertPolicy;
import static com.chubb.apac.policy.infrastructure.messaging.KafkaTestSupport.pollInto;
import static com.chubb.apac.policy.infrastructure.messaging.KafkaTestSupport.send;
import static com.chubb.apac.policy.infrastructure.messaging.KafkaTestSupport.statusChanged;
import static com.chubb.apac.policy.infrastructure.messaging.KafkaTestSupport.withKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.chubb.apac.policy.service.PolicySummaryService;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.cache.CacheManager;
import org.springframework.jdbc.core.JdbcTemplate;

/** The status-change consumer against real Kafka and PostgreSQL (A9, D17). */
@ExtendWith(OutputCaptureExtension.class)
class StatusChangeConsumerIT extends AbstractMessagingIT {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PolicySummaryService summaryService;

    @Autowired
    private CacheManager cacheManager;

    @AfterEach
    void deleteOwnPolicies() {
        jdbc.update("DELETE FROM policy WHERE policy_number LIKE 'POL-996%'");
    }

    @Test
    void should_applyOnce_when_sameEventIdArrivesTwice(CapturedOutput output) {
        UUID policy = insert("POL-996001", "ACTIVE");
        UUID eventId = UUID.randomUUID();

        sendStatusChange(eventId, policy, "CANCELLED");
        sendStatusChange(eventId, policy, "CANCELLED");

        await().atMost(TIMEOUT).until(() -> output.getOut().contains("duplicate event skipped eventId=" + eventId));
        assertThat(statusOf(policy)).isEqualTo("CANCELLED");
        assertThat(versionOf(policy)).as("updated exactly once").isEqualTo(1);
        assertThat(processedCount(eventId)).isEqualTo(1);
    }

    @Test
    void should_recordButNotUpdate_when_statusIsAlreadyTheTarget(CapturedOutput output) {
        UUID policy = insert("POL-996002", "ACTIVE");
        UUID eventId = UUID.randomUUID();

        sendStatusChange(eventId, policy, "ACTIVE");

        await().atMost(TIMEOUT).until(() -> processedCount(eventId) == 1);
        assertThat(versionOf(policy)).isZero();
    }

    @Test
    void should_evictSummaryCache_when_statusChangeApplied() {
        UUID policy = insert("POL-996003", "PENDING");
        summaryService.getSummary(30);
        assertThat(cacheManager.getCache(PolicySummaryService.CACHE_NAME).get(30)).as("cached").isNotNull();

        sendStatusChange(UUID.randomUUID(), policy, "ACTIVE");

        await().atMost(TIMEOUT).until(() -> cacheManager.getCache(PolicySummaryService.CACHE_NAME).get(30) == null);
        assertThat(statusOf(policy)).isEqualTo("ACTIVE");
    }

    @Test
    void should_deadLetterWithoutApplying_when_transitionNotAllowed(CapturedOutput output) {
        UUID policy = insert("POL-996004", "CANCELLED");
        UUID eventId = UUID.randomUUID();

        try (KafkaConsumer<String, String> dlt = dltConsumer()) {
            sendStatusChange(eventId, policy, "ACTIVE");

            ConsumerRecord<String, String> dead = awaitDeadLetter(dlt, policy.toString());
            assertThat(header(dead, MessagingConfig.DLT_REASON_HEADER))
                    .startsWith("InvalidStatusTransitionException")
                    .contains("cannot move from CANCELLED to ACTIVE");
            assertThat(header(dead, "kafka_dlt-original-topic")).isEqualTo(KafkaTopics.POLICY_STATUS_CHANGED);
            assertThat(dead.value()).contains(eventId.toString());
        }
        await().atMost(TIMEOUT).until(() -> output.getOut().lines().anyMatch(line ->
                line.contains("event dead-lettered topic=" + KafkaTopics.POLICY_STATUS_CHANGED)
                        && line.contains("key=" + policy) && line.contains("\"level\":\"WARN\"")));
        assertThat(statusOf(policy)).isEqualTo("CANCELLED");
        assertThat(processedCount(eventId)).as("rolled back with the failed attempt").isZero();
    }

    @Test
    void should_deadLetter_when_policyUnknown() {
        UUID unknown = UUID.randomUUID();

        try (KafkaConsumer<String, String> dlt = dltConsumer()) {
            sendStatusChange(UUID.randomUUID(), unknown, "ACTIVE");

            ConsumerRecord<String, String> dead = awaitDeadLetter(dlt, unknown.toString());
            assertThat(header(dead, MessagingConfig.DLT_REASON_HEADER)).startsWith("PolicyNotFoundException");
        }
    }

    @Test
    void should_deadLetterOriginalBytes_when_payloadIsMalformed() {
        String key = UUID.randomUUID().toString();
        String malformed = "{\"eventId\": not-json";

        try (KafkaConsumer<String, String> dlt = dltConsumer()) {
            send(KAFKA.getBootstrapServers(), KafkaTopics.POLICY_STATUS_CHANGED, key, malformed);

            ConsumerRecord<String, String> dead = awaitDeadLetter(dlt, key);
            assertThat(dead.value()).isEqualTo(malformed);
            assertThat(header(dead, MessagingConfig.DLT_REASON_HEADER)).startsWith("malformed payload");
        }
    }

    @Test
    void should_deadLetter_when_statusValueIsUnknown() {
        UUID policy = insert("POL-996005", "ACTIVE");

        try (KafkaConsumer<String, String> dlt = dltConsumer()) {
            sendStatusChange(UUID.randomUUID(), policy, "SUSPENDED");

            ConsumerRecord<String, String> dead = awaitDeadLetter(dlt, policy.toString());
            assertThat(header(dead, MessagingConfig.DLT_REASON_HEADER)).startsWith("malformed payload");
        }
        assertThat(statusOf(policy)).isEqualTo("ACTIVE");
    }

    private UUID insert(String policyNumber, String status) {
        UUID id = UUID.randomUUID();
        insertPolicy(jdbc, id, policyNumber, status, false);
        return id;
    }

    private void sendStatusChange(UUID eventId, UUID policyId, String newStatus) {
        send(KAFKA.getBootstrapServers(), KafkaTopics.POLICY_STATUS_CHANGED, policyId.toString(),
                statusChanged(eventId, policyId, newStatus));
    }

    private KafkaConsumer<String, String> dltConsumer() {
        return consumer(KAFKA.getBootstrapServers(), KafkaTopics.POLICY_STATUS_CHANGED_DLT);
    }

    private static ConsumerRecord<String, String> awaitDeadLetter(KafkaConsumer<String, String> dlt, String key) {
        List<ConsumerRecord<String, String>> seen = new ArrayList<>();
        await().atMost(TIMEOUT).until(() -> !withKey(pollInto(dlt, seen), key).isEmpty());
        return withKey(seen, key).getFirst();
    }

    private String statusOf(UUID id) {
        return jdbc.queryForObject("SELECT status FROM policy WHERE id = ?", String.class, id);
    }

    private long versionOf(UUID id) {
        return jdbc.queryForObject("SELECT version FROM policy WHERE id = ?", Long.class, id);
    }

    private int processedCount(UUID eventId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM processed_event WHERE event_id = ?", Integer.class, eventId);
    }
}
