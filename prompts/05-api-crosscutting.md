# 05 — API layer and cross-cutting concerns

- PolicyController implements the generated PoliciesApi. It's thin: map the request to criteria, call the service, and map the result to DTOs. Put the mappers in `api/mapper`.
- Sort parsing: whitelist {policyNumber, policyholderName, premiumAmount, effectiveDate, expiryDate, status}. An unknown field gives a 400.
- GlobalExceptionHandler (@RestControllerAdvice) returns ProblemDetail for: bean validation, type mismatch, malformed or unreadable JSON body (`HttpMessageNotReadableException` → 400), duplicate IDs in a flag request (a domain `DuplicatePolicyIdsException` → 400 listing the duplicates, A2), bad sort, from>to dates, PolicyNotFoundException (404), and a generic 500 that doesn't leak a stack trace. Include the correlationId property.
- CorrelationIdFilter: read or generate X-Correlation-Id, put it in the MDC, and echo it on the response.
- Logback: JSON in the default profile, plain console in `local`. Log one line per request with method, path, status and duration in ms.
- Actuator: expose health and info initially; enable liveness and readiness groups; db health is included. (Phase 8 widens exposure to include `caches` and `metrics` for the cache demo.)

Add @WebMvcTest tests for status codes, validation and the error body shape.
