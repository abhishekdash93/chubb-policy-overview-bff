/**
 * Kafka adapters (D11, D13): the after-commit publisher of {@code PolicyFlaggedForReview}, the
 * idempotent {@code PolicyStatusChanged} consumer with its DLT, topic declarations and Kafka health.
 * Everything here is switched off by {@code app.messaging.enabled=false}. Event schemas: docs/EVENTS.md.
 */
package com.chubb.apac.policy.infrastructure.messaging;
