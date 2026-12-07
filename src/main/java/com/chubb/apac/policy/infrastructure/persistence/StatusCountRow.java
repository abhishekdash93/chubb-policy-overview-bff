package com.chubb.apac.policy.infrastructure.persistence;

import com.chubb.apac.policy.domain.model.PolicyStatus;

/** Projection row for the count-by-status GROUP BY query. */
record StatusCountRow(PolicyStatus status, long count) {
}
