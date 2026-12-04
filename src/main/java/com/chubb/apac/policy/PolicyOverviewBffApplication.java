package com.chubb.apac.policy;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;

// DataSource auto-configuration is excluded until phase 3 adds the database.
@SpringBootApplication(exclude = DataSourceAutoConfiguration.class)
public class PolicyOverviewBffApplication {

    public static void main(String[] args) {
        SpringApplication.run(PolicyOverviewBffApplication.class, args);
    }
}
