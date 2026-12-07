package com.chubb.apac.policy.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

@ExtendWith(OutputCaptureExtension.class)
class RequestLoggingFilterTest {

    private final RequestLoggingFilter filter = new RequestLoggingFilter();

    @Test
    void should_logMethodPathStatusAndDuration_butNotTheQueryString(CapturedOutput output) throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/v1/policies");
        request.setQueryString("q=Tan%20Wei%20Ming");
        var response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) -> ((MockHttpServletResponse) res).setStatus(404));

        assertThat(output).contains("method=GET", "path=/api/v1/policies", "status=404", "durationMs=")
                .doesNotContain("Tan");
    }
}
