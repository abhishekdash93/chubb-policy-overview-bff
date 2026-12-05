package com.chubb.apac.policy.domain.model;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PageQueryTest {

    @ParameterizedTest
    @CsvSource({"0, 1", "0, 100", "999, 20"})
    void should_accept_when_pageAndSizeWithinBounds(int page, int size) {
        assertThatCode(() -> new PageQuery(page, size, PolicySort.DEFAULT)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @CsvSource({"-1, 20", "0, 0", "0, 101"})
    void should_reject_when_pageOrSizeOutOfBounds(int page, int size) {
        assertThatThrownBy(() -> new PageQuery(page, size, PolicySort.DEFAULT))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void should_reject_when_sortMissing() {
        assertThatThrownBy(() -> new PageQuery(0, 20, null)).isInstanceOf(NullPointerException.class);
    }
}
