package com.chubb.apac.policy.infrastructure.config;

import static net.logstash.logback.argument.StructuredArguments.kv;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * One log line per request: method, path, status and duration in ms, as separate JSON fields.
 * Logs the path only, never the query string or body: {@code q} may contain a policyholder name (PII).
 * Actuator calls (health probes every few seconds) are logged at DEBUG to keep the log readable.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class RequestLoggingFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RequestLoggingFilter.class);

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long start = System.nanoTime();
        try {
            chain.doFilter(request, response);
        } finally {
            long durationMs = (System.nanoTime() - start) / 1_000_000;
            String path = request.getRequestURI();
            Object[] fields = {kv("method", request.getMethod()), kv("path", path),
                    kv("status", response.getStatus()), kv("durationMs", durationMs)};
            if (path.startsWith("/actuator")) {
                log.debug("http request {} {} {} {}", fields);
            } else {
                log.info("http request {} {} {} {}", fields);
            }
        }
    }
}
