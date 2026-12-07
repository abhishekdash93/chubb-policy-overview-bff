package com.chubb.apac.policy.infrastructure.messaging;

import com.chubb.apac.policy.domain.exception.InvalidStatusTransitionException;
import com.chubb.apac.policy.domain.exception.PolicyNotFoundException;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.Serializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.kafka.ConcurrentKafkaListenerContainerFactoryConfigurer;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.kafka.support.serializer.DelegatingByTypeSerializer;
import org.springframework.kafka.support.serializer.ErrorHandlingDeserializer;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.springframework.kafka.support.serializer.JsonSerializer;
import org.springframework.kafka.support.serializer.DeserializationException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.util.backoff.ExponentialBackOff;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;

/**
 * Kafka wiring (D11, D21, D26, A9). Serialisers and deserialisers use the application's
 * {@link ObjectMapper}, so timestamps are ISO-8601 strings and unknown fields are ignored (additive
 * schema changes keep the version). No Java type headers: the topic and envelope define the type.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "app.messaging.enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(MessagingProperties.class)
public class MessagingConfig {

    public static final String PUBLISHER_EXECUTOR = "kafkaPublisher";
    /** Header on every DLT record: the root cause of the failure, readable without a stack trace. */
    public static final String DLT_REASON_HEADER = "dlt-reason";

    private static final Logger log = LoggerFactory.getLogger(MessagingConfig.class);
    private static final int PARTITIONS = 3;
    private static final String DLT_SUFFIX = ".DLT";

    // ---- Topics (D21): created by the app, broker auto-create is off. The DLT needs the same
    // partition count because the recoverer writes to the failed record's partition number.

    @Bean
    NewTopic policyFlaggedTopic() {
        return TopicBuilder.name(KafkaTopics.POLICY_FLAGGED).partitions(PARTITIONS).replicas(1).build();
    }

    @Bean
    NewTopic policyStatusChangedTopic() {
        return TopicBuilder.name(KafkaTopics.POLICY_STATUS_CHANGED).partitions(PARTITIONS).replicas(1).build();
    }

    @Bean
    NewTopic policyStatusChangedDltTopic() {
        return TopicBuilder.name(KafkaTopics.POLICY_STATUS_CHANGED_DLT).partitions(PARTITIONS).replicas(1).build();
    }

    // ---- Publishing (D26)

    /**
     * Bounded, so a broker outage can never pile up unbounded work. When the queue is full the
     * rejected batch's events are logged at ERROR as lost, each with its IDs (D11).
     */
    @Bean(name = PUBLISHER_EXECUTOR)
    ThreadPoolTaskExecutor kafkaPublisher(MessagingProperties properties) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(properties.publisher().threads());
        executor.setMaxPoolSize(properties.publisher().threads());
        executor.setQueueCapacity(properties.publisher().queueCapacity());
        executor.setThreadNamePrefix("kafka-publisher-");
        executor.setRejectedExecutionHandler((task, pool) -> {
            if (task instanceof PublishBatchTask batch) {
                batch.logAllLost("publisher queue full");
            } else {
                log.error("kafka publisher rejected a task it does not know: {}", task);
            }
        });
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(15);
        return executor;
    }

    /**
     * One producer for events and dead letters. Values are JSON, except raw {@code byte[]}: the
     * recoverer forwards the original bytes of a message that could not be deserialised.
     */
    @Bean
    ProducerFactory<String, Object> kafkaProducerFactory(KafkaProperties kafkaProperties, ObjectMapper objectMapper) {
        Map<Class<?>, Serializer<?>> valueSerializers = new LinkedHashMap<>();
        valueSerializers.put(byte[].class, new ByteArraySerializer());
        valueSerializers.put(Object.class, new JsonSerializer<>(objectMapper));
        return new DefaultKafkaProducerFactory<>(kafkaProperties.buildProducerProperties(null),
                new StringSerializer(), new DelegatingByTypeSerializer(valueSerializers, true));
    }

    @Bean
    KafkaTemplate<String, Object> kafkaTemplate(ProducerFactory<String, Object> kafkaProducerFactory) {
        return new KafkaTemplate<>(kafkaProducerFactory);
    }

    // ---- Consuming (A9)

    /**
     * Malformed JSON (or an unknown status) fails in the {@link ErrorHandlingDeserializer}, which
     * hands the error to the error handler instead of looping on the record: it goes to the DLT.
     */
    @Bean
    ConsumerFactory<String, EventEnvelope<PolicyStatusChangedPayload>> statusChangedConsumerFactory(
            KafkaProperties kafkaProperties, ObjectMapper objectMapper) {
        JavaType envelopeType = objectMapper.getTypeFactory()
                .constructParametricType(EventEnvelope.class, PolicyStatusChangedPayload.class);
        JsonDeserializer<EventEnvelope<PolicyStatusChangedPayload>> json =
                new JsonDeserializer<>(envelopeType, objectMapper, false);
        return new DefaultKafkaConsumerFactory<>(kafkaProperties.buildConsumerProperties(null),
                new StringDeserializer(), new ErrorHandlingDeserializer<>(json));
    }

    /** Boot's configurer applies {@code spring.kafka.listener.*} and the error handler below. */
    @Bean
    @SuppressWarnings({"unchecked", "rawtypes"})
    ConcurrentKafkaListenerContainerFactory<String, EventEnvelope<PolicyStatusChangedPayload>> kafkaListenerContainerFactory(
            ConcurrentKafkaListenerContainerFactoryConfigurer configurer,
            ConsumerFactory<String, EventEnvelope<PolicyStatusChangedPayload>> statusChangedConsumerFactory) {
        ConcurrentKafkaListenerContainerFactory<String, EventEnvelope<PolicyStatusChangedPayload>> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        configurer.configure((ConcurrentKafkaListenerContainerFactory) factory,
                (ConsumerFactory) statusChangedConsumerFactory);
        return factory;
    }

    /**
     * Transient failures (DB down, optimistic-lock conflict) are retried with exponential backoff,
     * then dead-lettered. Failures retrying cannot fix go to the DLT at once. A racing duplicate
     * never gets here: the listener acknowledges it.
     */
    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, Object> kafkaTemplate, MessagingProperties properties) {
        // Explicit destination: Spring Kafka 3.x defaults to "<topic>-dlt", which would not exist (broker
        // auto-create is off). Same partition number, so the DLT has the same partition count (D21).
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(kafkaTemplate,
                (record, exception) -> new TopicPartition(deadLetterTopic(record.topic()), record.partition()));
        recoverer.setHeadersFunction((record, exception) -> {
            RecordHeaders headers = new RecordHeaders();
            headers.add(DLT_REASON_HEADER, reason(exception).getBytes(StandardCharsets.UTF_8));
            return headers;
        });

        ExponentialBackOff backOff = new ExponentialBackOffWithMaxRetries(properties.retry().maxRetries());
        backOff.setInitialInterval(properties.retry().initialInterval().toMillis());
        backOff.setMultiplier(properties.retry().multiplier());

        DefaultErrorHandler handler = new DefaultErrorHandler(recoverer, backOff);
        handler.addNotRetryableExceptions(
                InvalidStatusTransitionException.class,
                PolicyNotFoundException.class,
                InvalidEventException.class); // DeserializationException is not retryable by default
        // Spring Kafka logs neither retries nor a successful dead-letter at INFO or above.
        handler.setRetryListeners(new ConsumerFailureLogger());
        return handler;
    }

    static String deadLetterTopic(String topic) {
        return topic + DLT_SUFFIX;
    }

    /** The root cause, without the listener wrapper, e.g. "Policy … cannot move from CANCELLED to ACTIVE." */
    static String reason(Exception exception) {
        Throwable cause = exception;
        while (cause instanceof ListenerExecutionFailedException && cause.getCause() != null) {
            cause = cause.getCause();
        }
        if (cause instanceof DeserializationException) {
            Throwable root = cause.getCause() != null ? cause.getCause() : cause;
            return "malformed payload: " + root.getClass().getSimpleName();
        }
        return cause.getClass().getSimpleName() + ": " + cause.getMessage();
    }
}
