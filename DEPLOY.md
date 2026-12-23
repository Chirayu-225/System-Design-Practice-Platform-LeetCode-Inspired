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

The two services share one secret. Make it in PowerShell and keep it for step 4:

```powershell
$b = New-Object byte[] 32; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Convert]::ToBase64String($b)
```

Also choose an admin username and a new password (10 or more characters).

## 3. Google and GitHub sign-in

People sign in with Google or GitHub. Each is optional: without its two variables, its button is hidden and the app runs normally. Admins don't use this; they sign in with a password at `/admin/login`.

If your site's address is not `https://scaleit-app.onrender.com`, use your own address everywhere below.

### Google

1. Open the [Google Cloud console](https://console.cloud.google.com/) and create a project named `ScaleIT` (no billing needed).
2. Open **Google Auth Platform** ([direct link](https://console.cloud.google.com/auth/overview)) and choose **Get started**. App name `ScaleIT`, your support email, audience **External**, your contact email, then **Create**.
3. Under **Audience**, choose **Publish app**. Until you do, only the test users you list can sign in. The app asks only for the email address, so Google needs no review.
4. Under **Clients**, choose **Create client**, type **Web application**, name `ScaleIT web`.
5. Leave **Authorized JavaScript origins** empty. Under **Authorized redirect URIs** add both:

```
https://scaleit-app.onrender.com/login/oauth2/code/google
http://localhost:8080/login/oauth2/code/google
```

6. Choose **Create** and copy the client ID and the client secret straight away: the secret may not be shown again.

### GitHub

A GitHub OAuth app has one callback URL, so make two apps: one for the site, one for your computer.

1. Open [GitHub > Settings > Developer settings > OAuth Apps](https://github.com/settings/developers) and choose **New OAuth App**.
2. For the site enter:
   - Application name: `ScaleIT`
   - Homepage URL: `https://scaleit-app.onrender.com`
   - Authorization callback URL: `https://scaleit-app.onrender.com/login/oauth2/code/github`
3. Choose **Register application**, copy the **Client ID**, then **Generate a new client secret** and copy it.
4. For your computer, repeat with:
   - Application name: `ScaleIT local`
   - Homepage URL: `http://localhost:8080`
   - Authorization callback URL: `http://localhost:8080/login/oauth2/code/github`

### Add the values to a Render service that already exists

Render does not ask for new `sync: false` variables on an existing service, so add them by hand:

1. Render dashboard > `scaleit-app` > **Environment** > **Edit** (or **Add Environment Variable**).
2. Add these four, using the Google client and the GitHub app made for the site:
   - `GOOGLE_CLIENT_ID`
   - `GOOGLE_CLIENT_SECRET`
   - `GITHUB_CLIENT_ID`
   - `GITHUB_CLIENT_SECRET`
3. Choose **Save, rebuild, and deploy** (or **Save and deploy**).

For a new deployment, enter them in step 4 instead.

### On your computer

Put the Google values and the `ScaleIT local` GitHub values in `.env`, restart, and open **http://localhost:8080** (not `127.0.0.1`, which would not match the callback URL).

## 4. Render (both services)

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
| `ADMIN_USERNAME`, `ADMIN_PASSWORD` | you | admin account, created on first start; signs in at `/admin/login` |
| `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET` | you (step 3) | Google sign-in; empty hides the button |
| `GITHUB_CLIENT_ID`, `GITHUB_CLIENT_SECRET` | you (step 3) | GitHub sign-in; empty hides the button |
| `AUTH_ENABLED` | `render.yaml`: `true` | never set `false` on a public site |
| `SESSION_COOKIE_SECURE` | `render.yaml`: `true` | cookie only sent over HTTPS |
| `CLIENT_IP_HEADER` | `render.yaml`: `CF-Connecting-IP` | visitor address for sign-in throttling |
| `GRADING_DAILY_LIMIT` | `render.yaml`: `50` | new gradings per UTC day for all users together; `0` = no limit |
| `REGISTRATION_OPEN` | `render.yaml`: `true` | `false` stops new accounts; existing ones can still sign in |
| `PORT`, `RENDER_EXTERNAL_URL` | set by Render | do not add them; the second gives the https callback address |
| `PUBLIC_URL` | optional, you | only for a custom domain, e.g. `https://scaleit.example.com`; also change the callback URLs in step 3 |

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

## 5. Check the deployment

Replace the URLs with yours. A sleeping service takes a minute or more to answer.

```powershell
curl.exe --max-time 300 https://scaleit-grader.onrender.com/health
```

```powershell
curl.exe --max-time 300 https://scaleit-app.onrender.com/actuator/health/live
```

Then in a browser:

1. Open the app, sign in with Google or GitHub, and submit an answer to a problem. A score should appear.
2. Sign out, then sign in with the other one. If both use the same email address you get the same account, with the same history.
3. Open `/admin/login` and sign in as the admin.
4. **Check the visitor address.** Sign out, try `/admin/login` once with a wrong password, then open `scaleit-app` > **Logs** and find `Failed sign-in from ...`. It must show your own public address:

```powershell
curl.exe https://api.ipify.org
```

(Your browser may use IPv6, in which case the log shows an IPv6 address.) If the log shows some other address, sign-in throttling is not seeing visitors correctly: check `CLIENT_IP_HEADER`.

## What "free" means here

- **Sleeping.** A free service stops after 15 minutes without incoming requests and takes about a minute to start; the Spring app can take longer on the small free CPU. A grading sent while the grader is waking is retried until it gets through. When someone opens a page, the app also wakes the grader in the background, at most once in 10 minutes.
- **Signed out after sleep.** Sessions and throttle counters are in memory, so a restart signs everyone out. Accounts, attempts and queued gradings are in Neon and survive.
- **750 instance hours a month** are shared by all free services in your Render workspace. Two services that sleep stay within it. Do **not** add an uptime pinger: keeping both awake needs about 1,460 hours and Render would suspend them, and it would keep Neon awake too.
- **Daily limit.** Each grading is normally two model calls (score, then improvement), more if a call is retried. Admin dry runs and the problem generator are not counted.
- **Admin dry run and generator** call the grader once. If it is still asleep they say "The grader is waking up": wait a minute and try again.

## Updating

Push to `main`. Render deploys after the GitHub checks pass (`autoDeployTrigger: checksPass`). Database migrations run on startup.
