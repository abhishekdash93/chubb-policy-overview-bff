package com.chubb.apac.policy.infrastructure.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Serves the static OpenAPI contract at {@code /openapi/**} so Swagger UI shows the
 * same file the server interfaces are generated from (D3), not a code-derived copy.
 */
@Configuration
public class OpenApiSpecWebConfig implements WebMvcConfigurer {

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/openapi/**")
                .addResourceLocations("classpath:/openapi/");
    }
}
