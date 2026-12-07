# 04 — Domain, service, persistence

Respect the layer rules in CLAUDE.md strictly. Before writing code, list the classes you will create per package and wait for my OK.

Domain (plain Java, no framework imports): Policy (record), PolicyStatus (owns the transition rules from A9: `canTransitionTo(target)`), LineOfBusiness, Region, Currency, PolicySearchCriteria, PageRequest/PageResult, PolicySummary, PolicyNotFoundException, FlagResult (flaggedIds, alreadyFlaggedIds, notFoundIds), port PolicyRepository (search, findById, findExistingIds, flagIfNotFlagged(ids) → the IDs actually updated, summary queries).

Infrastructure/persistence: PolicyEntity (JPA, `@Version` on `version`), SpringDataPolicyRepository (+ JpaSpecificationExecutor), PolicySpecifications (one static method per filter, combined, including `flagged` and `expiringWithinDays` from D22), PolicyPersistenceAdapter implementing the port, and a **hand-written** entity↔domain mapper (D14). `flagIfNotFlagged` runs one conditional UPDATE **per ID** as a single JDBC batch (`JdbcTemplate.batchUpdate`, ≤ 100 statements): `UPDATE policy SET flagged_for_review = TRUE, version = version + 1, updated_at = ? WHERE id = ? AND flagged_for_review = FALSE`. An update count of 1 = newly flagged; 0 = already flagged or not found (tell them apart with `findExistingIds`). If any count is `Statement.SUCCESS_NO_INFO` (-2), throw an `IllegalStateException` rather than guess (D16). No `RETURNING`. Explain your approach before coding it. Summary queries use GROUP BY projections. Never call findAll(). The adapter always appends `id` ascending to the sort as a tie-breaker (D9).

Service: PolicyQueryService, PolicyFlaggingService (@Transactional; **reject duplicate IDs with a 400** before processing — the OpenAPI list is a `List`, not a `Set`, so duplicates aren't silently dropped; classify remaining IDs into flagged / alreadyFlagged / notFound per A2), PolicySummaryService (uses a java.time.Clock bean so "expiring soon" is testable; includes `flaggedCount` per D19).

Include unit tests for the three services with Mockito, plus a plain unit test for the PolicyStatus transition table. Do not touch the api package yet.
