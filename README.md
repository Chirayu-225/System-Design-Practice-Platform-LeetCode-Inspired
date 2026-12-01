[![CI](https://github.com/Chirayu-225/System-Design-Practice-Platform-LeetCode-Inspired-/actions/workflows/ci.yml/badge.svg)](https://github.com/Chirayu-225/System-Design-Practice-Platform-LeetCode-Inspired-/actions/workflows/ci.yml)

# ScaleIT

**Practise system design and get your answer graded.**

You pick a design problem (a URL shortener, a payments ledger, a RAG platform...), write your answer in Markdown with optional Mermaid diagrams, and submit it. An AI grader scores it on six dimensions, explains each score, and then writes either an improved answer or the additions a staff engineer would make.

Under the hood, ScaleIT is mostly about **making slow, unreliable AI calls safe**: every grade is a durable job in PostgreSQL that survives crashes, restarts, retries and duplicate clicks without being lost or applied twice.

| | |
|---|---|
| **App** | Java 21, Spring Boot 3.5, Thymeleaf + htmx, PostgreSQL, Flyway |
| **Grader** | Python, FastAPI, httpx, Gemini and Groq (free tiers) with failover |
| **Tests** | JUnit unit tests, integration tests on a real Postgres, and 55 pytest tests |
| **Problems** | Open-ended: 12 seed problems plus any number added by admins, the AI generator, JSON import or users, across DBMS, SDE, AI Engineering and AI Security, at Learner / Experienced / Senior level |

---

## Contents

1. [How it works](#how-it-works)
2. [Architecture](#architecture)
3. [Accounts and the problem catalogue](#accounts-and-the-problem-catalogue)
4. [The job queue (the interesting part)](#the-job-queue-the-interesting-part)
5. [How an answer is scored](#how-an-answer-is-scored)
6. [Getting started (Windows)](#getting-started-windows)
7. [Configuration](#configuration)
8. [Testing and evaluation](#testing-and-evaluation)
9. [Monitoring](#monitoring)
10. [Project layout](#project-layout)
11. [Known limitations](#known-limitations)

---

## How it works

1. **Pick a problem.** Each problem has a prompt, a level, and a rubric: must-have points, red flags, and a weight for each scoring dimension.
2. **Write and submit.** The answer is saved as a `PENDING` attempt, together with a snapshot of the rubric, and a grading job is added to the queue in the same transaction. The page returns immediately.
3. **A worker grades it.** A background worker claims the job, sends the answer to the Python grader, validates the response, and saves the score.
4. **The page updates by itself.** htmx polls the result fragment until the attempt is `GRADED` (or `FAILED` with a readable reason).
5. **The improvement follows.** Once the score is saved, a second job asks the grader for an improvement: a full rewrite for weak answers, or targeted additions for strong ones.
6. **Track progress.** Every attempt is kept in your history, with per-dimension scores you can query ("what is my weakest area?").

---

## Architecture

```mermaid
flowchart LR
    U[Browser<br/>Thymeleaf + htmx] -->|submit answer| C[Spring Boot app]
    C -->|attempt + job,<br/>one transaction| DB[(PostgreSQL)]
    P[Job poller<br/>virtual threads] -->|claim with<br/>SKIP LOCKED + lease| DB
    P --> R[Job runner]
    R -->|POST /grade, /improve<br/>shared token| G[Python grader<br/>FastAPI]
    G -->|first choice| GEM[Gemini]
    G -->|on 429 or outage| GROQ[Groq]
    R -->|save score + complete job,<br/>one transaction| DB
    U -->|poll result| C
```

**Two services, one contract.**

- The **Spring app** owns everything that must be correct: the database, the queue, retries, validation, and the final score.
- The **Python grader** owns the AI calls: prompts, provider failover, and parsing the model's JSON.
- They agree through `contract/grading-contract.json`: the six dimensions, error codes (and whether each is retryable), scoring weights, and **shared test vectors**. Both sides load the same file and test against the same vectors, so they can't drift apart.

**Security between them.** The grader only listens on `127.0.0.1` and rejects any request without the shared `GRADER_TOKEN` (compared in constant time). The Spring app also binds to `127.0.0.1` by default, so nobody on your Wi-Fi can submit answers that spend your API quota.

---

## Accounts and the problem catalogue

**The catalogue is open-ended.** Problems come from four sources, and every one goes through the same validation gate before it is saved:

| Source | How | Starts as |
|---|---|---|
| Seed | Flyway migrations (the original 12) | Published |
| Admin | Editor at `/admin/problems/new`, or JSON import at `/admin/import` | Draft |
| AI | `/admin/generate`: pick a topic, domain and level; the grader writes the prompt, rubric, weights and tags | Draft |
| User | Any signed-in user at `/submit-problem` (at most 5 waiting at once) | In review |

```
DRAFT --> IN_REVIEW --publish--> PUBLISHED --archive--> ARCHIVED
   \________________\--reject--> REJECTED --reopen--> DRAFT
```

- **Validation gate** (`ProblemValidator`): title and prompt lengths, 3-12 must-haves, trade-offs, red flags, level expectations, weights 0-5 for all six dimensions, and 1-6 tags from a fixed vocabulary. Nothing invalid is ever stored.
- **Dry run**: grades a deliberately vague answer against the rubric. If it scores 4.0 or more, the rubric is too vague to grade fairly. AI- and user-written problems can't be published without a passing dry run, and editing a draft clears it.
- **Published problems are frozen**: attempts were made against that prompt.
- **Export** (`/admin/problems/export`) writes published problems in the same JSON format the importer reads.

**The board** (`/problems`) is paged (25 per page) and searched in Postgres: full-text search over title and prompt (`tsvector` + GIN index), filters for domain, level, topic tag and your progress (not started / attempted / solved, where solved means a best score of 7.0+). Every filter is a URL, so filtered views are shareable.

**Accounts.** Register at `/register`; attempts, history, progress and "where to focus" are per user and private (someone else's attempt is a 404). Set `ADMIN_USERNAME` and `ADMIN_PASSWORD` in `.env` to create an admin on startup; attempts made before accounts existed are given to that admin.

How the auth is built (no extra dependencies, because everything uses the JDK and Spring MVC already on the classpath):

- Passwords: PBKDF2-HMAC-SHA256, 600,000 iterations, random salt, constant-time compare.
- Sessions: HTTP session, new session id on sign-in (no session fixation), `HttpOnly` + `SameSite=Lax` cookie.
- CSRF: a per-session token on every POST (hidden field for forms, `X-CSRF-Token` header for htmx).
- Throttling: 10 failed sign-ins per account or 30 per address in 15 minutes, checked *before* the password.
- Access: `@RequireUser` / `@RequireAdmin` on controllers, checked by `AuthInterceptor`. A local-path check on `?next=` prevents open redirects.

If ScaleIT is ever deployed for real, swapping this for Spring Security is a reasonable next step; the annotations and session model map onto it directly.

---

## The job queue (the interesting part)

AI calls are slow (up to 90 s), rate-limited, and fail often. A naive design (an in-memory queue, or calling the grader inside the web request) loses work on a restart and can apply the same grade twice. ScaleIT uses a **durable queue in PostgreSQL**, with no message broker.

### Claiming jobs

```sql
UPDATE grading_job SET status = 'RUNNING', lease_token = ?, locked_until = now() + lease ...
 WHERE id IN (SELECT id FROM grading_job
               WHERE (status = 'QUEUED'  AND next_run_at  <= now())
                  OR (status = 'RUNNING' AND locked_until <  now())   -- expired lease: worker died
               ORDER BY next_run_at LIMIT ?
               FOR UPDATE SKIP LOCKED)
```

- **`FOR UPDATE SKIP LOCKED`**: any number of workers, threads or app instances can poll at the same time and never claim the same job. No leader election or distributed lock is needed.
- **Leases**: a claim is valid only until `locked_until`. If a worker crashes, its lease expires and another worker picks the job up. Nothing is lost.
- **Fencing tokens**: every write back (`complete`, `retryLater`, `kill`) checks `lease_token`. A slow worker whose lease has already expired can't overwrite the result of the worker that took over.

### Running a job

```
1. read the attempt                         (short transaction)
2. call the grader                          (NO transaction or lock held during the slow call)
3. in ONE transaction:
     re-read the attempt, save the score    (optimistic lock: UPDATE ... WHERE version = ?)
     queue the IMPROVE job
     complete this job with our lease token
   if either check fails, everything rolls back
```

Work is **at-least-once** (a crash after step 2 repeats the call), and every state change is **idempotent**, so repeating a job is harmless; it only spends quota.

### The other safety nets

| Problem | What handles it |
|---|---|
| User double-clicks Submit, or the browser retries the POST | **Idempotency key** per form: the same key returns the same attempt instead of a second paid grade |
| Provider rate limit or outage | Grader fails over Gemini → Groq; the job retries with **exponential backoff** (5 s up to 5 min), honouring `Retry-After` |
| A job keeps failing | After 5 tries it is **dead-lettered** (`status = 'DEAD'`), kept for inspection, and the attempt shows a clear error |
| Too many grader calls at once | A **semaphore bulkhead** on virtual threads (default 2 concurrent calls); extra jobs wait in the table, not in memory |
| Queue backing up | **Load shedding**: new submissions are refused while 20 or more jobs are open |
| One client spamming submits | **Sliding-window rate limit**: 6 submissions per minute per client |
| App shuts down mid-job | **Graceful shutdown**: stop claiming, give running jobs 10 s; unfinished ones are reclaimed when their lease expires |
| Editing a problem later | The rubric is **snapshotted** on each attempt, so an old grade keeps its original meaning |

Timing rules are checked at startup: the request timeout plus 2 s must fit inside the read timeout, and the read timeout plus 10 s must fit inside the lease. A job can never outlive its own lease.

---

## How an answer is scored

The grader scores six dimensions from 0 to 10:

| Dimension | What it looks for |
|---|---|
| `requirements` | Clarifies functional and non-functional requirements, scope, and estimates |
| `architecture` | Coherent high-level components, APIs, and data flow |
| `data_model` | Appropriate storage, schema, partitioning, and access patterns |
| `scalability` | Finds the bottlenecks and scales them with justified techniques |
| `tradeoffs` | Names alternatives and justifies the choices made |
| `reliability_security` | Failure modes, recovery, consistency under failure, and security |

- The **overall score** is a weighted mean, and **each problem sets its own weights** (a database problem weights `data_model` higher than a chatbot-security problem does).
- **Spring computes the official overall score**, not the AI. It uses `BigDecimal` with half-up rounding. The Python copy uses `Decimal` with the same rounding (Python's `round()` would turn 7.25 into 7.2 where Java gives 7.3), and both are tested against the shared vectors.
- The grader's output is **validated before it is saved**: every dimension present exactly once, scores in range, and a model name and prompt version recorded. Invalid output is retried, never stored.
- Each attempt also records the **model, prompt version, and token usage**, so any grade can be traced back to what produced it.

---

## Getting started (Windows)

### Prerequisites

- **Java 21** and **Maven**
- **Python 3.11+**
- **PostgreSQL** (local)
- A free **Gemini** and/or **Groq** API key, or none at all if you use stub mode

### 1. Create the databases (once)

```
psql -U postgres -f setup-db.sql
```

This creates the `scaleit` user and two databases: `scaleit` for the app, and `scaleit_test` for the integration tests. Flyway creates the tables and the 12 seed problems on first start.

### 2. Run

```
run.cmd
```

On the **first run**, `run.cmd` creates `.env` from `.env.example`, adds a random `GRADER_TOKEN`, and stops. Open `.env`, paste your `GEMINI_API_KEY` and/or `GROQ_API_KEY`, set `ADMIN_USERNAME` and `ADMIN_PASSWORD` (10+ characters) for the admin pages, and run `run.cmd` again.

From then on, `run.cmd`:

1. checks that ports 8080 and `GRADER_PORT` (default 8001) are free,
2. creates the grader's virtual environment and installs its requirements,
3. starts the grader in its own window,
4. starts the Spring app with the `dev` profile.

Open **http://127.0.0.1:8080**.

### No API keys? Use stub mode

Set `GRADER_MODE=stub` in `.env`. The grader returns fake but valid grades, uses no quota, and works offline. To watch retries and backoff happen, set `STUB_FAIL_RATE=0.5` (half of all calls fail) and `STUB_DELAY_S` to slow responses down.

---

## Configuration

Everything lives in **one `.env` file** at the project root, read by both the Spring app and the grader. `.env` is git-ignored; only `.env.example` is committed.

| Setting | Purpose |
|---|---|
| `GEMINI_API_KEY`, `GROQ_API_KEY` | Provider keys |
| `LLM_PROVIDERS` | Failover order, e.g. Gemini first, then Groq |
| `GEMINI_MODEL`, `GROQ_MODEL` | Model names (if grading fails with `PROVIDER_CONFIG`, check the provider's model list) |
| `GRADER_MODE` | `llm` for real grading, `stub` for offline development |
| `REWRITE_BELOW` | Below this score the improvement is a full rewrite; at or above, only additions |
| `STUB_FAIL_RATE`, `STUB_DELAY_S` | Fault injection in stub mode |
| `GRADER_PORT` | Port the grader listens on (Spring reads the same value) |
| `GRADER_TOKEN` | Shared secret between Spring and the grader; the app refuses to start without a strong one |
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | PostgreSQL connection |
| `ADMIN_USERNAME`, `ADMIN_PASSWORD` | Admin account created on startup (review queue, import, AI generator) |
| `REGISTRATION_OPEN` | `false` stops new sign-ups |
| `SESSION_COOKIE_SECURE` | `true` when served over HTTPS |

Tuning knobs (timeouts, lease, concurrency, retries, rate limits) are in `app/src/main/resources/application.yml`, each with a comment explaining it.

---

## Testing and evaluation

### Java (from `app/`)

```
mvn test      # unit tests: validator, backoff, rate limiter, grader client, contract
mvn verify    # + integration tests against the real scaleit_test database
```

The **integration tests** run the full Spring app on a real PostgreSQL with Flyway migrations applied, so the SQL that unit tests can't check is tested for real. Only the Python grader is faked. They cover:

- two workers claiming concurrently **never get the same job**,
- an **active lease is not stolen**; an **expired lease is reclaimed** and the old owner is **fenced out**,
- `retryLater` waits until `next_run_at`; a **dead job is never claimed again**,
- the full grading flow end to end, and the database constraints.

As a safety check, they refuse to run against any database whose name doesn't end in `_test`, because they wipe the attempt and job tables before each test.

### Python (from `grader/`)

```
.venv\Scripts\python -m pytest -q
```

### Grader quality evals

`grader/evals/cases.json` holds **12 golden answers** of known quality (weak, medium, strong), each with the score band a correct grader should give. Bands are never tuned to make a prompt pass; a band changes only with a written reason that cites the rubric.

```
.venv\Scripts\python -m evals.run --providers groq --repeats 2
.venv\Scripts\python -m evals.run --failover          # the real Gemini -> Groq router
```

Each run reports **band accuracy**, **consistency** (score spread across repeats), **ordering** (weak < medium < strong on the same problem), and **bias** per tier. The harness is quota-aware: it waits out `Retry-After` and stops early after repeated provider errors. Results are written to `grader/evals/results/` (git-ignored).

---

## Monitoring

Spring Boot Actuator exposes health and metrics at `/actuator`:

| Endpoint / metric | What it tells you |
|---|---|
| `/actuator/health` | App, database, and **grader reachability** |
| `scaleit.grade.latency` | Submit to `GRADED`, end to end (with 30 s / 60 s / 120 s SLO buckets) |
| `scaleit.jobs.open`, `scaleit.jobs.dead` | Queue depth and dead-lettered jobs |
| `scaleit.job.duration`, `scaleit.job.failures` | Per job kind, outcome, and error code |
| `scaleit.llm.tokens` | Tokens used, per model and direction |

**Service level objectives** (defined in `application.yml`): 95% of attempts graded within 60 s, 99% of accepted attempts ending `GRADED` rather than `FAILED`, and zero dead jobs.

Every log line carries a **correlation id** (`attempt-<id>-job-<id>-try-<n>`) that appears in both the Spring and the grader logs, so one grading run can be traced across both services.

---

## Project layout

```
ScaleIT/
├─ run.cmd                     start everything (Windows)
├─ setup-db.sql                one-time database setup
├─ .env.example                settings template (copied to .env)
├─ contract/
│  └─ grading-contract.json    shared by Java and Python: dimensions, error codes, weights, test vectors
├─ app/                        Spring Boot application
│  └─ src/main/java/dev/scaleit/
│     ├─ web/                  controllers (board, attempts, admin, submit), rate limiters, Markdown rendering
│     ├─ catalog/              board search, validation gate, review/publish/import/AI generation
│     ├─ auth/                 accounts, password hashing, sessions, CSRF, access checks
│     ├─ grading/              grader client, response validation, scoring
│     ├─ jobs/                 the durable queue: JobQueue, JobPoller, JobRunner, Backoff, metrics
│     ├─ domain/               Attempt, Problem, Rubric, GradeResult, ...
│     ├─ repo/                 Spring Data repositories
│     └─ config/               contract loading, startup checks, grader health
│  └─ src/main/resources/
│     ├─ db/migration/         Flyway migrations V1–V6 (never edited, only added)
│     ├─ templates/            Thymeleaf pages
│     └─ application.yml       settings, with comments and SLOs
└─ grader/                     Python grading service
   ├─ app/                     FastAPI app, prompts, providers + failover, scoring, schemas
   ├─ tests/                   pytest
   └─ evals/                   golden cases and the eval harness
```

---

## Known limitations

- **Runs locally only.** The app binds to `127.0.0.1` on purpose and isn't deployed. Accounts exist, but there is no email verification or password reset yet.
- **Sessions are in memory**, so a restart signs everyone out, and several instances would need a shared session store (Spring Session with Postgres or Redis).
- **Rate limits and sign-in throttling are per app instance**, held in memory. With several instances behind a load balancer, it would need to move to Redis or Postgres.
- **The AI grader tends to score harshly.** On the golden cases it lands about 1 to 1.4 points below the expected bands, and it was evaluated on only 12 cases. Treat scores as feedback, not as a verdict.
- **Free-tier quotas** limit how many answers can be graded per minute; that's why the default concurrency is 2.
- **The integration tests need a local PostgreSQL** (`scaleit_test`). There's no CI pipeline yet.
- **`run.cmd` is Windows-only.** On macOS or Linux, start the grader with `uvicorn app.main:app` from `grader/` and the app with `mvn spring-boot:run` from `app/`.
