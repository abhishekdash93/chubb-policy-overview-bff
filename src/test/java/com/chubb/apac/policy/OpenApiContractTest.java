package com.chubb.apac.policy;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OpenApiContractTest {

    @Autowired
    private TestRestTemplate rest;

    @Test
    void should_serveStaticSpec_when_requested() {
        var response = rest.getForEntity("/openapi/policies-api.yaml", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody())
                .contains("openapi: 3.0.3")
                .contains("/api/v1/policies/summary");
    }

    @Test
    void should_pointSwaggerUiAtStaticSpec_when_swaggerConfigRequested() {
        var page = rest.getForEntity("/swagger-ui/index.html", String.class);
        var config = rest.getForEntity("/v3/api-docs/swagger-config", String.class);

        assertThat(page.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(config.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(config.getBody())
                .contains("\"url\":\"/openapi/policies-api.yaml\"")
                .doesNotContain("\"url\":\"/v3/api-docs\"");
    }
}
