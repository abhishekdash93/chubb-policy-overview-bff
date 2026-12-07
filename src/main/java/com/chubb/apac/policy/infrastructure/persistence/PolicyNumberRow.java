package com.chubb.apac.policy.infrastructure.persistence;

import java.util.UUID;

/** Projection: a policy's ID and number, for event payloads. */
record PolicyNumberRow(UUID id, String policyNumber) {
}
