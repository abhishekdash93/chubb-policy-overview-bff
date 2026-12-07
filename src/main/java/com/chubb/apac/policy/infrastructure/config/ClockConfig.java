package com.chubb.apac.policy.infrastructure.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The single source of "now" and "today" for the services, so tests can fix time. UTC: "today" is
 * the UTC date, matching the database that wrote the seed dates (CURRENT_DATE in a UTC container).
 */
@Configuration
public class ClockConfig {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
