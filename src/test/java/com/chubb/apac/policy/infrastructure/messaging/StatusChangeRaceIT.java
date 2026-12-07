package com.chubb.apac.policy.infrastructure.messaging;

import static com.chubb.apac.policy.infrastructure.messaging.KafkaTestSupport.consumer;
import static com.chubb.apac.policy.infrastructure.messaging.KafkaTestSupport.insertPolicy;
import static com.chubb.apac.policy.infrastructure.messaging.KafkaTestSupport.pollInto;
import static com.chubb.apac.policy.infrastructure.messaging.KafkaTestSupport.send;
import static com.chubb.apac.policy.infrastructure.messaging.KafkaTestSupport.statusChanged;
import static com.chubb.apac.policy.infrastructure.messaging.KafkaTestSupport.withKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The race guard of A9: two consumers handle the same event at once (e.g. during a rebalance).
 * "The other consumer" is a test transaction that records the event ID and applies the change, then
 * waits. The app's consumer gets the same event, passes the existence check (the row is not committed
 * yet) and blocks on the primary key. Once the test commits, the app's INSERT fails, its transaction
 * rolls back and the listener treats it as a duplicate: one update, nothing in the DLT.
 */
@ExtendWith(OutputCaptureExtension.class)
class StatusChangeRaceIT extends AbstractMessagingIT {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @AfterEach
    void deleteOwnPolicies() {
        jdbc.update("DELETE FROM policy WHERE policy_number LIKE 'POL-995%'");
    }

    @Test
    void should_applyOnce_andNotDeadLetter_when_twoConsumersRaceOnTheSameEvent(CapturedOutput output) throws Exception {
        UUID policy = UUID.randomUUID();
        insertPolicy(jdbc, policy, "POL-995001", "ACTIVE", false);
        UUID eventId = UUID.randomUUID();

        CountDownLatch recorded = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> otherConsumer = CompletableFuture.runAsync(() ->
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    jdbc.update("INSERT INTO processed_event (event_id, processed_at) VALUES (?, CURRENT_TIMESTAMP)", eventId);
                    jdbc.update("UPDATE policy SET status = 'CANCELLED', version = version + 1 WHERE id = ?", policy);
                    recorded.countDown();
                    await().atMost(Duration.ofSeconds(60)).until(() -> release.getCount() == 0);
                }));
        assertThat(recorded.await(10, TimeUnit.SECONDS)).isTrue();

        try (KafkaConsumer<String, String> dlt = consumer(KAFKA.getBootstrapServers(), KafkaTopics.POLICY_STATUS_CHANGED_DLT)) {
            send(KAFKA.getBootstrapServers(), KafkaTopics.POLICY_STATUS_CHANGED, policy.toString(),
                    statusChanged(eventId, policy, "CANCELLED"));

            // The app's consumer is now waiting for our uncommitted processed_event row.
            await().atMost(Duration.ofSeconds(30)).until(this::someoneWaitsOnALock);
            release.countDown();
            otherConsumer.get(10, TimeUnit.SECONDS);

            await().atMost(Duration.ofSeconds(30))
                    .until(() -> output.getOut().contains("duplicate event skipped eventId=" + eventId));
            List<ConsumerRecord<String, String>> seen = new ArrayList<>();
            await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(5))
                    .until(() -> withKey(pollInto(dlt, seen), policy).isEmpty());
        }

        assertThat(jdbc.queryForObject("SELECT version FROM policy WHERE id = ?", Long.class, policy))
                .as("only the winner updated").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM processed_event WHERE event_id = ?", Integer.class, eventId))
                .isEqualTo(1);
    }

    /** Postgres-specific diagnostics; test code only. */
    private boolean someoneWaitsOnALock() {
        Integer waiting = jdbc.queryForObject(
                "SELECT COUNT(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND query LIKE 'INSERT INTO processed_event%'",
                Integer.class);
        return waiting != null && waiting > 0;
    }
}
