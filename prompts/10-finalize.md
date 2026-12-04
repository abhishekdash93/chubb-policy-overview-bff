# 10 — Finalise for the examiner

1. Write README.md using the existing skeleton: Overview, Architecture (Mermaid component diagram + layer rules), Quick start (one command + URLs), API reference (table + curl examples), Configuration (env vars), Testing (commands + coverage), Performance results, Caching and events, Demo link, Trade-offs, What's next.
2. Complete the existing docs/DEMO.md skeleton: replace every TODO by running each step against the running stack. It's a demo script covering: (a) start the stack; (b) list with filters + search, get by id, one 400 error; (c) summary twice → MISS log once, then `/actuator/caches` and the `cache.gets` hit metric; (d) flag 3 IDs (one new, one already flagged, one unknown) → show the three lists in the response, exactly ONE event in the consumer/Kafka UI, and that summary recomputes (MISS again); (e) send a status-change event twice → status updated once, "duplicate event skipped" in the logs, summary recomputed; (f) send an invalid transition (e.g. on a CANCELLED policy) → it lands in the DLT, visible in Kafka UI. Every step needs the exact command and the expected output.
3. Update docs/ARCHITECTURE.md with the final decisions and any deviations from NOTES.md. Then ask me to re-run k6 against the full stack (cache and Kafka on), and update docs/PERFORMANCE.md with the new numbers.
4. Audit the repo, including leftover `TODO` placeholders in docs/: secrets (including git history), stray files, TODOs, unused dependencies, dead code, consistent naming. List the findings and don't fix them silently.
5. Simulate an examiner: from a fresh clone of the GitHub repo, list the exact steps to a running API. Flag any manual step or anything that needs prior knowledge.
6. Give me 10 likely panel questions ("why not X?") with short answers grounded in this codebase, including caching consistency, Kafka delivery guarantees, optimistic locking and the transition rules.
7. Once I approve: commit and push to origin main, then show `git log --oneline` and `git status`.

Do NOT edit the Verdict/Why fields in .claude/ai-journal.md.
