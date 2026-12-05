package com.chubb.apac.policy.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class CorrelationIdFilterTest {

    private final CorrelationIdFilter filter = new CorrelationIdFilter();

    @Test
    void should_keepCallersId_inMdcDuringRequest_andClearItAfter() throws Exception {
        var request = new MockHttpServletRequest();
        request.addHeader(CorrelationIdFilter.HEADER, "abc-123_X.y");
        var response = new MockHttpServletResponse();
        var seenInMdc = new AtomicReference<String>();

        filter.doFilter(request, response, (req, res) -> seenInMdc.set(MDC.get(CorrelationIdFilter.MDC_KEY)));

        assertThat(seenInMdc.get()).isEqualTo("abc-123_X.y");
        assertThat(response.getHeader(CorrelationIdFilter.HEADER)).isEqualTo("abc-123_X.y");
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "two words", "line\nbreak", "{\"json\":1}"})
    void should_replaceUnsafeIds_soCallerInputNeverReachesLogs(String unsafe) {
        assertThat(CorrelationIdFilter.resolve(unsafe)).isNotEqualTo(unsafe).hasSize(36);
    }

    @Test
    void should_generateId_when_headerMissing() {
        assertThat(CorrelationIdFilter.resolve(null)).hasSize(36);
    }
}
