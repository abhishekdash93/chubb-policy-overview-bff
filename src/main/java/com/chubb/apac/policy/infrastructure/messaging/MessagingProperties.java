package com.chubb.apac.policy.infrastructure.messaging;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code app.messaging.*}.
 *
 * @param enabled   whether Kafka is used at all; {@code false} runs the core app without a broker
 * @param retry     consumer retries for transient errors before the DLT (A9)
 * @param publisher the bounded executor that publishes after commit, off the request thread (D26)
 */
@ConfigurationProperties("app.messaging")
public record MessagingProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue Retry retry,
        @DefaultValue Publisher publisher) {

    /** Exponential backoff: {@code initialInterval}, then × {@code multiplier}, {@code maxRetries} times. */
    public record Retry(
            @DefaultValue("3") int maxRetries,
            @DefaultValue("500ms") Duration initialInterval,
            @DefaultValue("2.0") double multiplier) {
    }

    /** Thread count and queue size of the {@code kafkaPublisher} executor. */
    public record Publisher(
            @DefaultValue("2") int threads,
            @DefaultValue("500") int queueCapacity) {
    }
}
