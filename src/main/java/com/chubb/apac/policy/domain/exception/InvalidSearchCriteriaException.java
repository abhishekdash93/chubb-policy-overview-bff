package com.chubb.apac.policy.domain.exception;

/** The search filters contradict each other, e.g. effectiveDateFrom after effectiveDateTo (A8). */
public class InvalidSearchCriteriaException extends RuntimeException {

    public InvalidSearchCriteriaException(String message) {
        super(message);
    }
}
