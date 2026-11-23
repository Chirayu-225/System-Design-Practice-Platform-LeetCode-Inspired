-- Per-problem dimension weights (grading contract v3).
--
-- Why: the overall score used to be the plain mean of six dimensions, so a Learner schema answer was
-- marked down for not discussing scale and failover, which its own rubric says are NOT expected
-- (eval 2026-11-22: library-medium scored 0 on scalability and reliability_security).
--
-- Weights are integers 0-5 in the order: requirements, architecture, data_model, scalability,
-- tradeoffs, reliability_security. The grader still scores and comments on all six; weights only
-- change how the overall score is averaged. Rule of thumb: Learner problems weight the core design
-- the rubric asks for and weight scale/reliability lightly; Senior problems weight scale, trade-offs
-- and reliability heavily. AI_SECURITY problems weight reliability_security heavily at every level,
-- because security is what they test.
--
-- Old attempts are not touched: they keep the rubric snapshot they were graded with (no weights =
-- equal weights), so their stored scores stay reproducible.
--
-- grader/evals/run.py parses the jsonb_set lines below; keep one problem per statement.

-- Normalized schema is the whole task; scale explicitly "NOT expected"; one index question.
UPDATE problem SET rubric = jsonb_set(rubric, '{weights}', '{"requirements": 3, "architecture": 1, "data_model": 5, "scalability": 1, "tradeoffs": 2, "reliability_security": 1}'::jsonb) WHERE slug = 'library-management-db';
-- SQL concurrency (data model) is the core, plus the hot row (scale) and payment-failure paths.
UPDATE problem SET rubric = jsonb_set(rubric, '{weights}', '{"requirements": 2, "architecture": 2, "data_model": 5, "scalability": 4, "tradeoffs": 3, "reliability_security": 4}'::jsonb) WHERE slug = 'order-inventory-consistency';
-- Consistency, failure modes, residency and justified choices all matter at Senior level.
UPDATE problem SET rubric = jsonb_set(rubric, '{weights}', '{"requirements": 3, "architecture": 4, "data_model": 5, "scalability": 4, "tradeoffs": 4, "reliability_security": 5}'::jsonb) WHERE slug = 'multi-region-payments-ledger';
-- End-to-end API/storage/code generation plus a cache; deep distribution not expected.
UPDATE problem SET rubric = jsonb_set(rubric, '{weights}', '{"requirements": 3, "architecture": 4, "data_model": 3, "scalability": 3, "tradeoffs": 2, "reliability_security": 1}'::jsonb) WHERE slug = 'url-shortener';
-- Connection management and capacity reasoning (scale), delivery semantics and ordering.
UPDATE problem SET rubric = jsonb_set(rubric, '{weights}', '{"requirements": 2, "architecture": 4, "data_model": 3, "scalability": 4, "tradeoffs": 3, "reliability_security": 3}'::jsonb) WHERE slug = 'realtime-chat';
-- Back-of-envelope math, sharded real-time design, assignment correctness under failure.
UPDATE problem SET rubric = jsonb_set(rubric, '{weights}', '{"requirements": 3, "architecture": 4, "data_model": 3, "scalability": 5, "tradeoffs": 4, "reliability_security": 4}'::jsonb) WHERE slug = 'ride-hailing-dispatch';
-- Basic RAG pipeline is the task; grounding and the "I don't know" path are reliability; scale not expected.
UPDATE problem SET rubric = jsonb_set(rubric, '{weights}', '{"requirements": 2, "architecture": 5, "data_model": 3, "scalability": 1, "tradeoffs": 2, "reliability_security": 3}'::jsonb) WHERE slug = 'college-faq-rag-bot';
-- Security-correct retrieval and regression gating (reliability_security) lead; latency budget is scale.
UPDATE problem SET rubric = jsonb_set(rubric, '{weights}', '{"requirements": 2, "architecture": 4, "data_model": 3, "scalability": 3, "tradeoffs": 3, "reliability_security": 5}'::jsonb) WHERE slug = 'enterprise-rag-platform';
-- Platform reliability, governance and failure handling, with justified build-vs-buy trade-offs.
UPDATE problem SET rubric = jsonb_set(rubric, '{weights}', '{"requirements": 3, "architecture": 4, "data_model": 2, "scalability": 4, "tradeoffs": 4, "reliability_security": 5}'::jsonb) WHERE slug = 'llm-gateway-platform';
-- Finding the issues and putting authorization in code is the task (security); storage and scale barely matter.
UPDATE problem SET rubric = jsonb_set(rubric, '{weights}', '{"requirements": 2, "architecture": 3, "data_model": 1, "scalability": 1, "tradeoffs": 2, "reliability_security": 5}'::jsonb) WHERE slug = 'support-bot-prompt-injection';
-- Layered controls outside the model and tool-chain threat modelling; little storage or scale.
UPDATE problem SET rubric = jsonb_set(rubric, '{weights}', '{"requirements": 2, "architecture": 3, "data_model": 1, "scalability": 1, "tradeoffs": 3, "reliability_security": 5}'::jsonb) WHERE slug = 'agent-tool-guardrails';
-- Org-wide security platform with CI/CD and runtime integration and explicit operational trade-offs.
UPDATE problem SET rubric = jsonb_set(rubric, '{weights}', '{"requirements": 3, "architecture": 4, "data_model": 2, "scalability": 3, "tradeoffs": 4, "reliability_security": 5}'::jsonb) WHERE slug = 'llm-redteam-monitoring-platform';
