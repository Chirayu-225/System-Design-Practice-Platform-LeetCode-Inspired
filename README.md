[![CI](https://github.com/Chirayu-225/System-Design-Practice-Platform-LeetCode-Inspired/actions/workflows/ci.yml/badge.svg)](https://github.com/Chirayu-225/System-Design-Practice-Platform-LeetCode-Inspired/actions/workflows/ci.yml)

# ScaleIT

**Live: https://scaleit-app.onrender.com** (free hosting that sleeps when idle, so the first load can take a minute or more)

ScaleIT is a system-design practice site in the style of LeetCode. You pick a problem, write your answer in Markdown (Mermaid diagrams work), and an AI grader scores it on six dimensions, explains each score, and then writes either an improved answer or the additions a staff engineer would make. Most of the engineering goes into making slow, rate-limited, failure-prone AI calls safe: every grade is a durable job in PostgreSQL that survives crashes, restarts, retries and double clicks without being lost or applied twice.

![Problem board](docs/screenshots/board.png)

## Features

- **Problem board** with full-text search (Postgres `tsvector` + GIN), filters for domain, level, topic tag and your progress (not started, attempted, solved), and paging. Every filtered view is a shareable URL, and unknown filter values are ignored rather than rejected.
- **Four domains, three levels:** DBMS, SDE, AI Engineering and AI Security, at Learner, Experienced and Senior level.
- **Answer editor** with Markdown and Mermaid rendering.
- **AI grading** on six dimensions (requirements, architecture, data model, scalability, trade-offs, reliability and security) with per-dimension comments, strengths and gaps. Each problem sets its own dimension weights, and the overall score is computed by the Java app, not by the model.
- **Improvement step:** a second job writes a full rewrite for weak answers or targeted additions for strong ones.
- **Accounts:** sign in with Google, per-user history and progress. Attempts are private. Admins have a separate password sign-in. The site has a [privacy page](https://scaleit-app.onrender.com/privacy).
- **Open-ended catalogue:** problems can come from an admin editor, JSON import and export, or an AI generator. All go through one validation gate and a draft, review, publish lifecycle.
- **Dry run** for AI-generated problems before they can be published (see the design notes below).
- **Operations:** health check that includes the grader, metrics for grade latency, queue depth, dead jobs and token use, and a correlation id that appears in both services' logs.

![A graded answer](docs/screenshots/result.png)

## Architecture

```mermaid
flowchart LR
    B["Browser<br/>Thymeleaf + htmx"] -->|"submit answer"| A["Spring Boot app<br/>(web, auth, catalogue)"]
    A -->|"attempt + job<br/>in one transaction"| DB[("PostgreSQL<br/>attempts, problems,<br/>grading_job queue")]
    subgraph Worker["Same Spring process"]
        P["JobPoller<br/>claim with SKIP LOCKED + lease"] --> R["JobRunner"]
    end
    P <-->|"claim, complete,<br/>retry, release"| DB
    R -->|"POST /grade, /improve, /draft-problem<br/>shared token"| G["Python grader<br/>FastAPI"]
    G -->|"first choice"| GEM["Gemini"]
    G -->|"on 429 or outage"| GQ["Groq"]
    R -->|"save score + complete job<br/>in one transaction"| DB
    B -->|"poll result fragment"| A
```

Two services share one contract file, `contract/grading-contract.json`. The Spring app owns everything that must be correct: the database, the queue, retries, response validation and the final score. The Python grader owns the model calls: prompts, provider failover and parsing the model's JSON.

## Design decisions and tradeoffs

### A durable queue in Postgres, not a broker

Grading calls take up to 90 seconds, hit free-tier rate limits and fail often, so the grade is never computed inside the web request. Submitting an answer inserts the attempt and a `grading_job` row in one transaction. A poller then claims jobs with `FOR UPDATE SKIP LOCKED`, which lets any number of workers or app instances poll at once without taking the same job twice and without a leader or a distributed lock.

- **Leases:** a claim is valid until `locked_until`. If the worker dies, the lease expires and the job is claimed again.
- **Fencing:** every write back (`complete`, `retryLater`, `kill`) is a compare-and-set on the lease token, and "save the grade" and "complete the job" share one transaction. A slow worker whose lease already expired has its write rolled back instead of overwriting the new owner's result. The grade is also version-checked (`UPDATE ... WHERE version = ?`).
- **Shutdown:** on SIGTERM the poller stops claiming and gives running jobs a grace period. Jobs still running after it are released back to the queue with the try refunded, so the next start picks them up at once. After a hard kill nothing can release a job, so it is reclaimed when its lease expires.
- **Retries:** exponential backoff that honours `Retry-After`, then a dead-letter state after the maximum number of tries. A bulkhead limits concurrent grader calls, and new submissions are refused while too many jobs are open.
- **Idempotency:** each submit form carries a key, so a double click or a retried POST returns the same attempt instead of a second paid grade.

*Tradeoffs.* Delivery is at-least-once: a crash after the grader call repeats the call, and the state changes are idempotent so repeating is harmless but spends quota. Polling adds up to a poll interval of latency (an after-commit event wakes the poller immediately in the common case), and throughput is bounded by what one Postgres can do, which is far more than a free-tier AI quota allows. In exchange there is no broker to run, and the queue is plain SQL that you can inspect and test against a real database. The integration tests do exactly that: concurrent claims, expired leases, fenced-out zombies, graceful shutdown and a killed app.

### A separate grader and a shared JSON contract

The model calls live in a small Python service, because the provider SDK and prompt iteration are easier there and because a slow, flaky dependency is better isolated behind an HTTP boundary. The two sides agree through `contract/grading-contract.json`: the dimensions, the error codes (and whether each is retryable), the scoring weights and shared test vectors. Both sides load the file and run the same vectors, so they cannot drift apart silently. Spring validates every response before saving it (all six dimensions exactly once, scores in range, a model name and prompt version) and recomputes the weighted overall score with `BigDecimal` half-up rounding, so the model never decides the number. The grader listens on `127.0.0.1` and requires a shared token.

*Tradeoff.* Two processes to run and one more failure mode (grader down), in exchange for a clean boundary and a contract that is tested from both sides.

### A dry run for AI-generated problems

A generated rubric can be too vague to grade fairly. The dry run grades a deliberately weak, vague answer against the new rubric: a usable rubric scores it below 4.0, and a higher score means the rubric rewards anything. AI-generated problems cannot be published until a dry run passes, and editing a draft clears the result. Published problems are frozen, and every attempt keeps a snapshot of its rubric, so an old grade keeps its meaning.

*Limits.* It catches one failure (a rubric that is too lenient) and nothing else. It does not check that the problem is good, that the rubric is correct, or that the grader is not too harsh, and the dry run is itself a model call, so it is noisy. An admin still reviews every problem before it goes live.

### Google sign-in for people, a password for admins

![Sign-in page](docs/screenshots/sign-in.png)

People sign in with Google through Spring Security's OAuth2 client, so new users never give the site a password. Only an email Google has verified (the `email_verified` claim) is accepted. The access token is dropped as soon as sign-in finishes.

Admins sign in with a password on a separate page and can never be reached through Google: the sign-in code refuses it, and a database constraint keeps an admin account from having an email and an account with an email from becoming an admin.

Spring Security does only the Google handshake. The rest is hand-built: PBKDF2-HMAC-SHA256 with 600,000 iterations and a random salt for admin passwords, a new session id on sign-in, `HttpOnly` and `SameSite=Lax` cookies, a per-session CSRF token on every POST, and failed-sign-in throttling for the admin page (10 per account or 30 per address in 15 minutes, checked before the password; an IPv6 /64 network counts as one address, and only one password is checked at a time). Access is enforced by `@RequireUser` and `@RequireAdmin` annotations; a normal user who opens an admin URL gets a 404. It was built this way to make the mechanics explicit.

*Limits.* This has not been audited. Sessions and throttle counters live in memory, so a restart signs everyone out and several instances would not share them. There is no admin password reset or MFA, and two accounts that already exist can't be merged. For a larger deployment I would use a shared session store. `AUTH_ENABLED=false` is a local testing switch that makes everyone an admin called `dev`; never expose it.

![Admin review with dry run](docs/screenshots/admin-review.png)

## Known limitations

- **Local by default.** Run locally, the app binds to `127.0.0.1`. To host it, follow [DEPLOY.md](DEPLOY.md) (Render and Neon free tiers); do not expose a local setup to a network as it is.
- **In-memory state.** Sessions, sign-in throttling and the per-user submission rate limit are held in memory per instance.
- **Grader quality is only partly measured.** The eval set has 12 golden answers. In the recorded Groq runs, band accuracy was 75% to 92% and the grader scored about 1.0 to 1.4 points below the expected bands on average. Treat scores as feedback, not a verdict. The Gemini runs stopped early on quota errors and used a model that Google retired on 1 December 2026, so there is no result for the current Gemini model (`gemini-3.5-flash-lite`). Scores from before and after that date are not comparable.
- **Free-tier quotas** limit grading throughput, which is why the default concurrency is 2.
- **Generated problems are unreviewed by default.** They start as drafts and need an admin to review and publish them.
- **Windows-first tooling.** `run.cmd` and the database setup notes assume Windows. Other platforms use the manual steps below. CI runs on Linux.
- **Free-tier hosting only.** Services sleep when idle, and there is no email.

## Quick start

You need Java 21, Maven, Python 3.11 or newer and a local PostgreSQL. A Gemini or Groq key is optional: stub mode returns fake but valid grades with no key and no network.

**1. Create the databases** (once; run as the `postgres` superuser):

```
psql -U postgres -f setup-db.sql
```

This creates the `scaleit` role, the `scaleit` database and `scaleit_test` for the integration tests. Flyway creates the tables on first start, and the app loads the bundled problems at startup.

**2. Windows:**

```
run.cmd
```

The first run creates `.env` from `.env.example`, adds a random `GRADER_TOKEN` and stops. Open `.env`, then either paste a `GEMINI_API_KEY` and/or `GROQ_API_KEY`, or set `GRADER_MODE=stub` to run without keys. To sign in, set `ADMIN_USERNAME` and `ADMIN_PASSWORD` (10 or more characters), or set up Google sign-in as described in [DEPLOY.md](DEPLOY.md#3-google-sign-in). Run `run.cmd` again. It starts the grader in its own window, then the app.

**2. macOS or Linux** (or Windows without `run.cmd`):

```
cp .env.example .env
```

In `.env`, set `GRADER_TOKEN` to a random string of 16 or more characters, choose `GRADER_MODE=stub` or add provider keys, and optionally set `ADMIN_USERNAME` and `ADMIN_PASSWORD`. Then start the grader and the app in two terminals:

```
cd grader
python -m venv .venv
.venv/bin/pip install -r requirements.txt
.venv/bin/python -m uvicorn app.main:app --host 127.0.0.1 --port 8001
```

```
cd app
mvn spring-boot:run -Dspring-boot.run.profiles=dev
```

(On Windows without `run.cmd`, use `.venv\Scripts\` instead of `.venv/bin/`.)

**3. Open** http://localhost:8080, sign in (the admin signs in at `/admin/login`), pick a problem and submit an answer.

**Run the tests:**

```
cd app && mvn verify          # unit tests, then integration tests on the scaleit_test database
cd app && node --test src/test/js/app.test.mjs   # the page script (Node 20+, no packages)
cd grader && python -m pytest -q
```

None of them needs an API key. The integration tests wipe the attempt and job tables, so they refuse to run on any database whose name does not end in `_test`. All settings live in the single root `.env` file; the tuning knobs (timeouts, lease, concurrency, retries, rate limits) are commented in `app/src/main/resources/application.yml`.

## Tech stack

- **App:** Java 21 (virtual threads), Spring Boot 3.5, Spring MVC, Spring Security OAuth2 client, Spring Data JPA, Thymeleaf, htmx, Flyway, Actuator, CommonMark
- **Database:** PostgreSQL (full-text search, `SKIP LOCKED` queue)
- **Grader:** Python 3.11, FastAPI, Pydantic, httpx, Gemini and Groq with failover
- **Front end:** server-rendered pages, htmx for partial updates, EasyMDE editor, Mermaid
- **Tests:** JUnit 5 and Mockito, integration tests on a real Postgres, pytest, a golden-answer eval harness for the grader
- **CI:** GitHub Actions (`mvn verify` with a Postgres service container, and pytest)
