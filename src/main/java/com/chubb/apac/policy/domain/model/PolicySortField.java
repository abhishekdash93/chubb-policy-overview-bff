package com.chubb.apac.policy.domain.model;

/** Fields a policy list may be sorted by: the whitelist of D9. Anything else is rejected. */
public enum PolicySortField {
    POLICY_NUMBER,
    POLICYHOLDER_NAME,
    PREMIUM_AMOUNT,
    EFFECTIVE_DATE,
    EXPIRY_DATE,
    STATUS
}
