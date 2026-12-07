# 06 — Test suite

Review the existing tests first and tell me the gaps before adding anything.
Then add:
- PolicyApiIT: @SpringBootTest(webEnvironment=RANDOM_PORT) + Testcontainers PostgreSQL (`postgres:17-alpine`) as a **singleton container** started once per JVM in an abstract `AbstractIntegrationTest` (D12; phase 9 adds Kafka to the same base), Liquibase runs the full changelog including the `seed` context. Cover list with each filter, q search, sort, paging boundaries and stability (no row repeated across pages with the default sort), get by id (200/404), flag (mixed new / already flagged / not found; duplicate IDs → 400; version incremented only for newly flagged), multi-value filters, the `flagged` and `expiringWithinDays` filters (the expiring count from the list matches the summary), and summary totals matching a direct SQL count.
- LayeredArchitectureTest (ArchUnit): domain depends only on java.*; service doesn't access infrastructure or api; api doesn't access infrastructure; no cycles between packages.
- Tests for the mappers and specifications where logic exists.
Each test name should describe behaviour (should_return404_when_policyDoesNotExist). Run ./mvnw verify and report the JaCoCo coverage for service and domain.
