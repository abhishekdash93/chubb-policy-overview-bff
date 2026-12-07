package com.chubb.apac.policy.domain.exception;

import java.util.UUID;

/** No policy exists with the requested ID. */
public class PolicyNotFoundException extends RuntimeException {

    private final UUID policyId;

    public PolicyNotFoundException(UUID policyId) {
        super("Policy " + policyId + " was not found.");
        this.policyId = policyId;
    }

    public UUID getPolicyId() {
        return policyId;
    }
}
