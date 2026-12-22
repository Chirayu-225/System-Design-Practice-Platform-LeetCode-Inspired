# Deploying ScaleIT for free: Render + Neon

Two Render **free** web services (the Spring app and the Python grader, both Docker, Singapore) and one **Neon** free Postgres. Nothing here needs a paid plan.

```
browser -> scaleit-app (Render) -> scaleit-grader (Render) -> Gemini / Groq
                 |
                 +-> Neon Postgres (Singapore)
```

## Before you start

- This repository pushed to GitHub, with CI green on `main`.
- A [Neon](https://neon.tech) account and a [Render](https://render.com) account.
- At least one AI key: [Gemini](https://aistudio.google.com/apikey) or [Groq](https://console.groq.com/keys). Use keys from accounts without billing enabled, so they cannot cost money.

## 1. Neon (database)

1. In the Neon console choose **New project**. Name `scaleit`, region **AWS Asia Pacific (Singapore)**. Keep the default Postgres version (17 or newer).
2. Open **Connect** on the project dashboard. Turn **Connection pooling off** (the app has its own pool, and migrations need a direct connection).
3. Note the host, database, user and password. From a string like
   `postgresql://neondb_owner:PASSWORD@ep-example-123456.ap-southeast-1.aws.neon.tech/neondb?sslmode=require`
   you need:

| Render variable | Value |
|---|---|
| `DB_URL` | `jdbc:postgresql://ep-example-123456.ap-southeast-1.aws.neon.tech/neondb?sslmode=require` |
| `DB_USER` | `neondb_owner` |
| `DB_PASSWORD` | the password |

`DB_URL` starts with `jdbc:` and contains **no** user or password. The host must not contain `-pooler`.

You do not create any tables. The app does it on first start and loads the bundled problems.

## 2. Make a grader token

The two services share one secret. Make it in PowerShell and keep it for step 3:

```powershell
$b = New-Object byte[] 32; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Convert]::ToBase64String($b)
```

Also choose an admin username and a new password (10 or more characters).

## 3. Render (both services)

1. In the Render dashboard choose **New > Blueprint** and connect this repository. Render reads `render.yaml`.
2. Render asks for the values marked `sync: false`. Enter them as below. For `GRADER_URL` enter `https://scaleit-grader.onrender.com` for now.
3. Choose **Apply** (or **Deploy Blueprint**). Check that both services show the **Free** plan.
4. Open `scaleit-grader` and copy its real URL (Render adds a suffix if the name is taken). If it differs from what you entered, open `scaleit-app` > **Environment**, fix `GRADER_URL` and save, which redeploys the app.

The first build takes several minutes.

### `scaleit-app` variables

| Variable | Where it comes from | Meaning |
|---|---|---|
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | you (step 1) | Neon database |
| `GRADER_URL` | you | `https://` URL of `scaleit-grader`, no trailing slash |
| `GRADER_TOKEN` | you (step 2) | must be identical on both services |
| `ADMIN_USERNAME`, `ADMIN_PASSWORD` | you | admin account, created on first start |
| `AUTH_ENABLED` | `render.yaml`: `true` | never set `false` on a public site |
| `SESSION_COOKIE_SECURE` | `render.yaml`: `true` | cookie only sent over HTTPS |
| `CLIENT_IP_HEADER` | `render.yaml`: `CF-Connecting-IP` | visitor address for sign-in throttling |
| `GRADING_DAILY_LIMIT` | `render.yaml`: `50` | new gradings per UTC day for all users together; `0` = no limit |
| `REGISTRATION_OPEN` | `render.yaml`: `true` | `false` stops new sign-ups |
| `PORT` | set by Render | do not add it |

The image also sets `SERVER_ADDRESS=0.0.0.0`, JVM memory limits, a database pool of 5, and limits `/actuator` to a health check without details. Leave `SPRING_PROFILES_ACTIVE` unset (no `dev` profile).

### `scaleit-grader` variables

| Variable | Where it comes from | Meaning |
|---|---|---|
| `GRADER_TOKEN` | you (step 2) | same value as the app |
| `GEMINI_API_KEY`, `GROQ_API_KEY` | you | if you have only one, leave the other empty |
| `GRADER_MODE` | `render.yaml`: `llm` | `stub` returns fake grades and uses no quota |
| `LLM_PROVIDERS` | `render.yaml`: `gemini,groq` | failover order |
| `GEMINI_MODEL`, `GROQ_MODEL` | `render.yaml` | change if a provider retires a model |
| `REWRITE_BELOW` | `render.yaml`: `8.0` | score below which a full rewrite is written |
| `PORT` | set by Render | do not add it |

Optional, with sensible defaults: `LLM_CALL_TIMEOUT_S` (45), `GRADER_MAX_CONCURRENCY` (2), `GRADER_DEFAULT_TIMEOUT_MS` (90000).

A change to `value:` lines is made in `render.yaml` and pushed. Values marked `sync: false` are changed in the dashboard.

## 4. Check the deployment

Replace the URLs with yours. A sleeping service takes a minute or more to answer.

```powershell
curl.exe --max-time 300 https://scaleit-grader.onrender.com/health
```

```powershell
curl.exe --max-time 300 https://scaleit-app.onrender.com/actuator/health/live
```

Then in a browser:

1. Open the app, sign in as the admin, and submit an answer to a problem. A score should appear.
2. **Check the visitor address.** Sign out, try to sign in once with a wrong password, then open `scaleit-app` > **Logs** and find `Failed sign-in from ...`. It must show your own public address:

```powershell
curl.exe https://api.ipify.org
```

(Your browser may use IPv6, in which case the log shows an IPv6 address.) If the log shows some other address, sign-in throttling is not seeing visitors correctly: check `CLIENT_IP_HEADER`.

## What "free" means here

- **Sleeping.** A free service stops after 15 minutes without incoming requests and takes about a minute to start; the Spring app can take longer on the small free CPU. A grading sent while the grader is waking is retried until it gets through.
- **Signed out after sleep.** Sessions and throttle counters are in memory, so a restart signs everyone out. Accounts, attempts and queued gradings are in Neon and survive.
- **750 instance hours a month** are shared by all free services in your Render workspace. Two services that sleep stay within it. Do **not** add an uptime pinger: keeping both awake needs about 1,460 hours and Render would suspend them, and it would keep Neon awake too.
- **Daily limit.** Each grading is normally two model calls (score, then improvement), more if a call is retried. Admin dry runs and the problem generator are not counted.
- **Admin dry run and generator** call the grader once, without retries. If the grader is asleep and they fail, wait a minute and try again.

## Updating

Push to `main`. Render deploys after the GitHub checks pass (`autoDeployTrigger: checksPass`). Database migrations run on startup.
