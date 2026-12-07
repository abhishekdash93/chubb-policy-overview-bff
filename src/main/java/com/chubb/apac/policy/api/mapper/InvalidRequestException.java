package com.chubb.apac.policy.api.mapper;

/**
 * A request that is well-formed but not acceptable at the API boundary and that bean validation
 * cannot express (e.g. a sort field outside the whitelist). Mapped to 400.
 */
public class InvalidRequestException extends RuntimeException {

    public InvalidRequestException(String message) {
        super(message);
    }
}
