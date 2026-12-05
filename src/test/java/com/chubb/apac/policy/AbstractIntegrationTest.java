package com.chubb.apac.policy;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.CacheManager;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;

/**
 * Base for integration tests (D12): one PostgreSQL and one Kafka container per test JVM, started once
 * and shared by every subclass (singleton container pattern), so the Spring context is cached across
 * classes too. Liquibase runs the real changelog with the default {@code seed} context; the app creates
 * its topics, because broker auto-create is off as in docker-compose (D21).
 * Ryuk removes the containers when the JVM exits.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
// Several cached contexts share one broker; only messaging ITs run the consumer (AbstractMessagingIT),
// otherwise another context in the same group could take their events.
@TestPropertySource(properties = "spring.kafka.listener.auto-startup=false")
public abstract class AbstractIntegrationTest {

    public static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    public static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.9.1")
            .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false");

    static {
        POSTGRES.start();
        KAFKA.start();
    }

    @Autowired
    private CacheManager cacheManager;

    /**
     * Tests change data with plain SQL, which bypasses cache eviction; start every test with empty
     * caches so no test sees figures cached by another.
     */
    @BeforeEach
    void clearCaches() {
        cacheManager.getCacheNames().forEach(name -> cacheManager.getCache(name).clear());
    }

    @DynamicPropertySource
    static void containerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }
}
