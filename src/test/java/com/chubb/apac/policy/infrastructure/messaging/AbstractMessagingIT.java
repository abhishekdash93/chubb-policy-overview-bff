package com.chubb.apac.policy.infrastructure.messaging;

import com.chubb.apac.policy.AbstractIntegrationTest;
import org.springframework.test.context.TestPropertySource;

/**
 * Messaging ITs share one context, the only one whose status-change consumer runs, so every event the
 * tests send is handled by the context they assert on (its cache, its logs).
 */
@TestPropertySource(properties = "spring.kafka.listener.auto-startup=true")
abstract class AbstractMessagingIT extends AbstractIntegrationTest {
}
