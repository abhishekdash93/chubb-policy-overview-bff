package com.chubb.apac.policy.domain.model;

import java.util.Objects;

/** Which page of results to return: zero-based page, size 1–100 (D8), and the sort. */
public record PageQuery(int page, int size, PolicySort sort) {

    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;

    public PageQuery {
        if (page < 0) {
            throw new IllegalArgumentException("page must be >= 0, was " + page);
        }
        if (size < 1 || size > MAX_SIZE) {
            throw new IllegalArgumentException("size must be between 1 and " + MAX_SIZE + ", was " + size);
        }
        Objects.requireNonNull(sort, "sort");
    }
}
