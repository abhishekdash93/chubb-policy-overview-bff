package com.chubb.apac.policy.infrastructure.messaging;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.jdbc.core.JdbcTemplate;

/** Raw Kafka clients and test-data helpers for the messaging ITs. No Spring serialisers involved. */
final class KafkaTestSupport {

    private KafkaTestSupport() {
    }

    /** Sends a raw string value (well-formed or not), as an upstream producer would. */
    static void send(String bootstrapServers, String topic, String key, String value) {
        Map<String, Object> props = Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers,
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        try (KafkaProducer<String, String> producer = new KafkaProducer<>(props)) {
            producer.send(new ProducerRecord<>(topic, key, value)).get();
        } catch (Exception e) {
            throw new IllegalStateException("test send failed", e);
        }
    }

    /** A consumer in a fresh group, reading the topic from the beginning. */
    static KafkaConsumer<String, String> consumer(String bootstrapServers, String topic) {
        Map<String, Object> props = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers,
                ConsumerConfig.GROUP_ID_CONFIG, "it-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props);
        consumer.subscribe(List.of(topic));
        return consumer;
    }

    /** Polls once and appends what arrived. Call repeatedly inside an Awaitility condition. */
    static List<ConsumerRecord<String, String>> pollInto(KafkaConsumer<String, String> consumer,
                                                         List<ConsumerRecord<String, String>> seen) {
        consumer.poll(Duration.ofMillis(200)).forEach(seen::add);
        return seen;
    }

    static List<ConsumerRecord<String, String>> withKey(List<ConsumerRecord<String, String>> records, Object key) {
        List<ConsumerRecord<String, String>> matching = new ArrayList<>();
        for (ConsumerRecord<String, String> record : records) {
            if (key.toString().equals(record.key())) {
                matching.add(record);
            }
        }
        return matching;
    }

    static String header(ConsumerRecord<String, String> record, String name) {
        Header header = record.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }

    static String statusChanged(UUID eventId, UUID policyId, String newStatus) {
        return """
                {"eventId":"%s","eventType":"PolicyStatusChanged","schemaVersion":1,\
                "occurredAt":"2026-12-05T10:00:00Z","correlationId":"it-%s",\
                "payload":{"policyId":"%s","newStatus":"%s"}}""".formatted(eventId, eventId, policyId, newStatus);
    }

    static void insertPolicy(JdbcTemplate jdbc, UUID id, String policyNumber, String status, boolean flagged) {
        jdbc.update("""
                INSERT INTO policy (id, policy_number, policyholder_name, line_of_business, status, premium_amount,
                    currency, effective_date, expiry_date, region, underwriter, flagged_for_review, created_at, updated_at)
                VALUES (?, ?, 'Messaging Test Holder', 'CASUALTY', ?, 3000.00, 'SGD',
                    CURRENT_DATE - 10, CURRENT_DATE + 355, 'SINGAPORE', 'Test Underwriter', ?,
                    CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)""", id, policyNumber, status, flagged);
    }
}
