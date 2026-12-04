# 08 — Caching (required)

Add caching with Spring Cache + Caffeine:
- Cache `policySummary` keyed by expiringWithinDays, with a configurable TTL (`app.cache.summary-ttl`, default 60s) and a max size.
- Do NOT cache list pages. Explain in NOTES.md why (key cardinality, staleness vs. gain).
- Evict it after a successful flag (after commit) and after a consumed status-change event (phase 9 will call the same eviction path, so expose it via a small port such as `PolicySummaryCacheInvalidator`).
- Keep cache annotations out of domain. Put them in the service or a decorator, and say which you chose and why.
- Demo hooks: log at INFO `summary cache MISS – computing` inside the cached method (it only runs on a miss). Expose actuator `caches` and `metrics`, and enable cache statistics (`recordStats`) so `cache.gets{result=hit|miss}` is visible.
- Tests: the second call hits the cache (the repository is called once); a flag evicts (the next call recomputes and the `flaggedCount` changes).
- Document what is cached, the key, the TTL, the eviction triggers and the multi-instance limitation in docs/ARCHITECTURE.md.
