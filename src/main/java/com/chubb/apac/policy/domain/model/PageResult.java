package com.chubb.apac.policy.domain.model;

import java.util.List;

/** One page of results with the totals the dashboard needs for its pager. */
public record PageResult<T>(List<T> content, int page, int size, long totalElements, int totalPages) {

    public PageResult {
        content = List.copyOf(content);
    }
}
