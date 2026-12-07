# 02 — OpenAPI contract (contract-first)

Write `src/main/resources/openapi/policies-api.yaml` (OpenAPI 3.0.3) per docs/REQUIREMENTS.md §2–3 and NOTES.md:
- GET /api/v1/policies: page (min 0, default 0), size (1–100, default 20), sort (string, pattern `^[a-zA-Z]+,(asc|desc)$`, default `effectiveDate,desc`; exactly one key, direction required; whitelist and the `id` tie-breaker documented in the description, D9), status[], lineOfBusiness[], region[] (arrays of the enums, `style: form`, `explode: true`, so `?status=ACTIVE&status=PENDING`), effectiveDateFrom, effectiveDateTo (date), q (2–100 chars), `flagged` (boolean), `expiringWithinDays` (1–365, meaning as A1) (D22). Response: PolicyPage {content, page, size, totalElements, totalPages}; 400 on bad input.
- GET /api/v1/policies/{id}: uuid; 200 Policy, 400 Problem (bad uuid), 404 Problem.
- PATCH /api/v1/policies/flag (body is an object, not a bare array: D23): FlagPoliciesRequest {policyIds: uuid[1..100] as a **List** (no `uniqueItems`; duplicate detection is a service-layer 400, not a schema rule — see A2), reason? (max 500)}; 200 FlagPoliciesResponse {flaggedIds, alreadyFlaggedIds, notFoundIds} (see A2/A3); 400 on validation.
- GET /api/v1/policies/summary: optional `expiringWithinDays` (1–365, default 30). Response: PolicySummary {countsByStatus: StatusCount[{status, count}], premiumByLineOfBusiness: PremiumTotal[{lineOfBusiness, currency, total}], expiringSoon {withinDays, count}, **flaggedCount** (integer, total policies with flaggedForReview = true — D19), generatedAt}. Every status appears in countsByStatus, even with count 0.
- Shared Problem schema (RFC 7807 + correlationId). Error responses per endpoint: **GET /policies** → 400/500 (never 404: an empty result is an empty list); **GET /policies/{id}** → 400/404/500; **PATCH /policies/flag** → 400/500 (never 404: unknown IDs go in `notFoundIds`, per A3); **GET /policies/summary** → 400/500 (never 404: it's an aggregate). Realistic examples. Tag: Policies.
- Enums: PolicyStatus and LineOfBusiness exactly as in REQUIREMENTS §3; Region (SINGAPORE, HONG_KONG, AUSTRALIA, JAPAN, THAILAND, MALAYSIA, INDONESIA, PHILIPPINES) and Currency (USD, SGD, HKD, AUD, JPY, THB) per D15/A6. The Policy schema has the 14 business fields only; `version` stays internal.
- Kafka events are NOT part of this spec (they're in docs/EVENTS.md).

Then configure openapi-generator-maven-plugin (generator `spring`, interfaceOnly=true, useSpringBoot3=true, useTags=true, skipDefaultInterface=true, openApiNullable=false, apiPackage `com.chubb.apac.policy.api.generated`, modelPackage `com.chubb.apac.policy.api.generated.model`).
Point springdoc's Swagger UI at the static spec.

Stop and show me the YAML for review before generating anything else.
