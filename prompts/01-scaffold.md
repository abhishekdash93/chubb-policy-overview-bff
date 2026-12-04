# 01 — Scaffold

Following CLAUDE.md:

**Step 1: toolchain spike (do this first, then stop and report).** On Java 25, with pinned plugin versions, prove that:
(a) `openapi-generator-maven-plugin` generates and compiles an interface from a throwaway one-path spec (`openApiNullable=false`, `useSpringBoot3=true`);
(b) JaCoCo instruments and reports a dummy unit test;
(c) Surefire and Failsafe both run;
(d) a Testcontainers smoke IT starts a `postgres:17-alpine` container against my Docker Engine (if it fails with "client version too old", override the Boot-managed `testcontainers.version`);
(e) a Mockito test runs without the dynamic-agent warning, with Mockito added as `-javaagent` in the Surefire `argLine`.
If anything fails on Java 25, show the error and propose a fix. Never lower the Java version. Once it passes, delete the spike files.

**Step 2: scaffold.**
- Create a Maven Spring Boot 3.5.x project (latest 3.5 patch; Java 25, `maven.compiler.release=25`) with groupId `com.chubb.apac`, artifactId `policy-overview-bff`, and base package `com.chubb.apac.policy`.
- Dependencies: web, validation, data-jpa, actuator, liquibase-core, postgresql (JDBC driver), springdoc-openapi-starter-webmvc-ui, logstash-logback-encoder. Test: spring-boot-starter-test, testcontainers (junit-jupiter, postgresql, kafka), archunit-junit5. No MapStruct and no Lombok (D14).
- Add the Maven wrapper, `.gitignore` (Java/Maven/IDE/.env), `.env.example` and `application.yml` with env-var placeholders and local defaults (no real secrets).
- Create empty packages api/, service/, domain/{model,port,exception}/ and infrastructure/{persistence,config}/, each with a `package-info.java` describing its responsibility.
- Configure Surefire for `*Test` and Failsafe for `*IT`, and add a JaCoCo report (JaCoCo ≥ 0.8.13 for Java 25).
- Disable Liquibase for now (`spring.liquibase.enabled=false`); phase 3 enables it.
- Pin every plugin version, and tell me if any plugin doesn't support Java 25.

- The repo is already initialised and connected to my GitHub `origin` (don't touch the remote). `.gitignore` must cover target/, .idea/, *.iml, .env, and also .DS_Store.

Don't add a database connection test yet. Exclude datasource auto-configuration for now (`@SpringBootApplication(exclude = DataSourceAutoConfiguration.class)`) so actuator health works without a DB; phase 3 removes the exclusion when the DB is ready. Stop after `./mvnw -q verify` passes and list the files you created.
