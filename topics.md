# Problem bank plan: 63 new system-design problems

Status: **waiting for approval.** Nothing has been generated. Once approved, I will generate drafts through
`/admin/generate` in batches of 10, run the dry run on each, and report which pass or fail and why.
Nothing will be published; you review and publish.

## How this was planned

- **Size:** 63 problems, on top of the 12 seeds (`library-management-db`, `order-inventory-consistency`,
  `multi-region-payments-ledger`, `url-shortener`, `realtime-chat`, `ride-hailing-dispatch`, `college-faq-rag-bot`,
  `enterprise-rag-platform`, `llm-gateway-platform`, `support-bot-prompt-injection`, `agent-tool-guardrails`,
  `llm-redteam-monitoring-platform`). None of the topics below repeats one of those or the archived
  `distributed-api-rate-limiter`.
- **Domains** (the generator's four categories): SDE 20, DBMS 15, AI Engineering 14, AI Security 14.
- **Levels:** Learner 18, Experienced 23, Senior 22.
- **Tags:** the generator picks tags itself from the 25 existing ones; the "Tags" column is what I am steering
  each topic towards through the topic text. Every tag is used by at least one new topic (see the coverage table).
- **Topic text:** each row's "Focus" is passed to the generator as its `topic` field, so the draft stays on that angle.

## SDE (20)

| # | Title | Level | Tags | Focus (passed as the topic) |
|---|---|---|---|---|
| 1 | Pastebin-style text sharing | Learner | api-design, storage, caching | Short links to text snippets, expiry, a read-heavy workload |
| 2 | Email and SMS reminder scheduler | Learner | queues, idempotency | Send a reminder at a chosen time exactly once, retries |
| 3 | Image upload and thumbnail service | Learner | storage, queues | Upload, async resizing, serving from object storage |
| 4 | Mobile game leaderboard | Learner | caching, real-time | Top-N and "my rank" for millions of players |
| 5 | Search-box autocomplete (typeahead) | Learner | search, caching | Prefix suggestions under 100 ms, popularity ranking |
| 6 | Rate-limited public weather API | Learner | rate-limiting, api-design | Per-key quotas for a read-only public API |
| 7 | News feed and timeline fan-out | Experienced | queues, caching, sharding | Fan-out on write vs read, celebrity accounts |
| 8 | Video upload and transcoding pipeline | Experienced | queues, storage | Chunked upload, parallel transcoding, retries |
| 9 | Distributed cron / job scheduler | Experienced | queues, idempotency, replication | Run each job once across many workers, missed runs |
| 10 | Concert ticket booking with seat holds | Experienced | consistency, idempotency | Seat holds with expiry, no double-selling during a spike |
| 11 | Collaborative document editing | Experienced | real-time, consistency | Concurrent edits, OT or CRDT, presence, offline |
| 12 | Web crawler | Experienced | queues, rate-limiting, storage | Politeness, deduplication, a frontier queue at scale |
| 13 | Nearby places search | Experienced | geo, search, caching | "Restaurants within 2 km", geohash or quadtree, ranking |
| 14 | Global CDN and cache invalidation | Senior | caching, multi-region | Edge caching, purge propagation, stale-while-revalidate |
| 15 | Distributed commit log (Kafka-style) | Senior | queues, replication | Partitions, ordering, replication, consumer groups |
| 16 | Metrics and logging platform | Senior | observability, storage, sharding | Ingest at 1M events/s, retention tiers, queries |
| 17 | API metering and usage-based billing | Senior | rate-limiting, api-design, observability | Exact usage counting, quotas, invoicing disputes |
| 18 | Distributed lock and leader election service | Senior | consistency, replication | Fencing tokens, lease expiry, split brain |
| 19 | File sync service (Dropbox-style) | Senior | storage, consistency, replication | Chunking, deduplication, conflict handling, sync protocol |
| 20 | Fleet tracking with geofence alerts | Senior | geo, real-time | Ingest GPS pings, geofence enter/exit alerts, history |

## DBMS (15)

| # | Title | Level | Tags | Focus |
|---|---|---|---|---|
| 21 | Hospital appointment scheduling schema | Learner | schema-design, indexing | Doctors, slots, patients, no double-booking |
| 22 | University course registration schema | Learner | schema-design, transactions | Seat limits, waitlists, prerequisites |
| 23 | Bank account transfers | Learner | transactions, consistency | Atomic transfers, isolation levels, avoiding lost updates |
| 24 | Blog with comments and tags | Learner | schema-design, search, indexing | Nested comments, tag queries, basic text search |
| 25 | IoT sensor time-series storage | Experienced | storage, indexing, sharding | Billions of readings, retention, downsampling |
| 26 | Multi-tenant SaaS schema | Experienced | schema-design, sharding, access-control | Shared vs separate schema, tenant isolation, noisy neighbours |
| 27 | Audit trail and history tracking | Experienced | schema-design, storage | Who changed what, soft deletes, temporal queries |
| 28 | Zero-downtime migration of a 2 TB table | Experienced | schema-design, replication | Online schema change, backfill, rollback plan |
| 29 | Faceted product search store | Experienced | search, indexing | Filters and counts, search index vs the primary database |
| 30 | Subscription billing and invoicing | Experienced | payments, idempotency, transactions | Proration, retries, invoice immutability |
| 31 | Sharding a social graph | Senior | sharding, replication | Friends-of-friends queries, shard keys, rebalancing |
| 32 | Active-active replication with conflict resolution | Senior | multi-region, replication, consistency | Last-write-wins vs CRDTs, conflict detection |
| 33 | Event-sourced orders with CQRS read models | Senior | consistency, queues, schema-design | Event store, projections, rebuilds, schema evolution |
| 34 | Change data capture to a data warehouse | Senior | replication, queues | Log-based CDC, ordering, backfills, schema drift |
| 35 | Hot keys and hot partitions | Senior | sharding, caching | Detecting and mitigating skew in a wide-column store |

## AI Engineering (14)

| # | Title | Level | Tags | Focus |
|---|---|---|---|---|
| 36 | Document summarizer app | Learner | llm-ops, caching | Long documents, chunking, cost per request, caching |
| 37 | Semantic search over product reviews | Learner | vector-search, search | Embeddings, an index, hybrid with keyword search |
| 38 | Meeting-notes summarizer | Learner | queues, llm-ops | Audio to transcript to summary, async jobs, retries |
| 39 | Resume screening assistant | Learner | llm-ops, evals | Structured extraction, bias risks, how to measure quality |
| 40 | Text-to-SQL analytics assistant | Experienced | evals, rag, access-control | Schema retrieval, safe query execution, accuracy evals |
| 41 | Support copilot with cited answers | Experienced | rag, evals | Retrieval from a knowledge base, citations, escalation |
| 42 | Embedding pipeline and index refresh | Experienced | vector-search, queues, observability | Re-embedding on change, versioned indexes, drift |
| 43 | LLM response caching and cost control | Experienced | caching, llm-ops, rate-limiting | Exact and semantic caches, budgets, model routing |
| 44 | Pull-request review assistant | Experienced | llm-ops, evals | Large diffs, context selection, false-positive rate |
| 45 | Multi-agent workflow orchestration | Senior | queues, observability, idempotency | Durable steps, retries, tracing, human approval |
| 46 | Prompt regression and eval platform | Senior | evals, observability | Golden sets, LLM judges, release gates for prompt changes |
| 47 | Real-time voice assistant | Senior | real-time, llm-ops | Streaming speech to text to LLM to speech, latency budgets |
| 48 | Model serving with canary rollouts | Senior | llm-ops, observability | GPU capacity, versioned rollouts, rollback on quality drops |
| 49 | Personalized recommendations with retrieval | Senior | vector-search, caching, real-time | Candidate retrieval, ranking, fresh signals, feature store |

## AI Security (14)

| # | Title | Level | Tags | Focus |
|---|---|---|---|---|
| 50 | Chat with uploaded documents, safely | Learner | prompt-injection | Hidden instructions in files, output handling |
| 51 | Preventing PII leaks in a chatbot | Learner | access-control | Redaction, logging, retention, what the model may see |
| 52 | Keeping secrets out of an LLM app | Learner | threat-modeling | API keys, prompts, logs, client-side exposure |
| 53 | Moderation for a children's tutoring bot | Learner | prompt-injection, evals | Input and output filters, measuring misses |
| 54 | Indirect prompt injection in a browsing assistant | Experienced | prompt-injection, rag | Untrusted web content, privilege separation |
| 55 | Least-privilege tool calling with approvals | Experienced | access-control, threat-modeling | Scoped tokens, confirmation steps, blast radius |
| 56 | Tenant isolation in a multi-tenant RAG | Experienced | access-control, vector-search | Per-tenant filtering, cross-tenant leakage tests |
| 57 | Jailbreak detection and output filtering | Experienced | prompt-injection, observability, evals | Layered detection, false positives, monitoring |
| 58 | Threat model for a code-executing agent | Experienced | threat-modeling, access-control | Sandboxing, network egress, secrets, supply chain |
| 59 | Model and dependency supply-chain integrity | Senior | threat-modeling | Signed weights, registries, pickle risks, provenance |
| 60 | Abuse and fraud detection for a public LLM API | Senior | rate-limiting, observability, threat-modeling | Account farming, scraping, cost attacks, response tiers |
| 61 | Secure plugin and tool marketplace for agents | Senior | access-control, threat-modeling, prompt-injection | Vetting, permissions, runtime isolation, revocation |
| 62 | Poisoning defences for a continuously updated RAG corpus | Senior | rag, threat-modeling | Ingestion controls, provenance, rollback, anomaly detection |
| 63 | Audit and incident response for an agent platform | Senior | observability, access-control | Tamper-evident logs, replay, containment, forensics |

## Coverage check

| Tag | Topics (new) | Tag | Topics (new) |
|---|---|---|---|
| api-design | 1, 6, 17 | search | 5, 13, 24, 29, 37 |
| schema-design | 21, 22, 24, 26, 27, 28, 33 | observability | 16, 17, 42, 45, 46, 48, 57, 60, 63 |
| indexing | 21, 24, 25, 29 | rag | 40, 41, 54, 62 |
| transactions | 22, 23, 30 | vector-search | 37, 42, 49, 56 |
| consistency | 10, 11, 18, 19, 23, 32, 33 | llm-ops | 36, 38, 39, 43, 44, 47, 48 |
| caching | 1, 4, 5, 7, 13, 14, 35, 36, 43, 49 | evals | 39, 40, 41, 44, 46, 53, 57 |
| sharding | 7, 16, 25, 26, 31, 35 | prompt-injection | 50, 53, 54, 57, 61 |
| replication | 9, 15, 18, 19, 28, 31, 32, 34 | access-control | 26, 40, 51, 55, 56, 58, 61, 63 |
| multi-region | 14, 32 | threat-modeling | 52, 55, 58, 59, 60, 61, 62 |
| queues | 2, 3, 7, 8, 9, 12, 15, 33, 34, 38, 42, 45 | geo | 13, 20 |
| idempotency | 2, 9, 10, 30, 45 | payments | 30 |
| rate-limiting | 6, 12, 17, 43, 60 | storage | 1, 3, 8, 12, 16, 19, 25, 27 |
| real-time | 4, 11, 20, 47, 49 | | |

`payments` and `multi-region` are thin (1 and 2 new topics). The seeds already carry them (the payments ledger
covers both), so I kept the new bank focused elsewhere. Say so if you want more.

## Plan for after approval

1. **Batches of 10** (7 batches: 10 + 10 + 10 + 10 + 10 + 10 + 3), through `/admin/generate` with each row's
   category, level and focus text. Drafts only.
2. **Dry run on every draft** right after its batch. I report pass or fail with the weak-answer score (must be
   below 4.0) and the reason, grouped per batch. Failed ones stay as drafts; I won't retry them unless you say so.
3. **Nothing is published.** No archive, reject or edit actions either, apart from the generator and dry run.
4. **Cost and limits:** each problem is two LLM calls (generate, then dry run), about 126 calls in total on the
   free Gemini and Groq tiers. If a provider rate-limits, a batch can stall or fail; I will pause and report
   rather than hammer the quota. Generated titles and slugs may differ slightly from the titles above.
5. **Auth:** `/admin` needs the admin login; I'll use the `testadmin` account already set up in `.env`
   (local database only).

## Decisions I need from you

- Approve the list as is, or tell me which topics to add, drop or reword.
- Is 63 fine, or do you want it trimmed to exactly 60 (I would drop #6, #24 and #39, the weakest three)?
- Run it against the local dev database (the one you are using now)? Drafts will appear in your review queue.
