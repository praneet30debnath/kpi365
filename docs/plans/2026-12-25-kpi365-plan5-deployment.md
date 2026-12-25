# KPI365 Plan 5: Deployment

**Goal:** KPI365 runs on the internet: the API and PostgreSQL on Railway (Singapore), the web app on Vercel calling `/api` on its own domain, invite and reset emails through Resend, with a runbook and a smoke test.

**Architecture:** The API ships as a Docker image built from `backend/Dockerfile` (multi-stage Maven build → Java 21 JRE runtime). Railway builds it from the `backend/` folder on every push to `main`, injects `PORT` and the database variables, and checks `/q/health/ready`. Vercel builds `frontend/` and rewrites `/api/*` to the Railway domain, so the refresh cookie stays first-party (spec §9). Flyway migrates the database at API start. Secrets live only in Railway and Vercel settings.

**Tech Stack:** Docker, Railway (API service + PostgreSQL 18, volume backups), Vercel (static SPA + rewrites), Resend, Quarkus 4 config, bash/Python smoke script.

**Spec:** `docs/specs/2026-11-27-kpi365-mvp-design.md` (§3 constraints, §7 architecture, §9 testing & ops). Roadmap: `docs/plans/2026-11-27-kpi365-roadmap.md`.

## Global Constraints

- No secret is ever committed or written into a doc: DB passwords, JWT keys, the platform owner password and the Resend API key are set by the owner in Railway/Vercel. Docs name the variables only.
- The image runs as a non-root user, has no build tools, and starts with `java -jar quarkus-run.jar` on `0.0.0.0:${PORT}`.
- Railway region Singapore for both services; the API reaches Postgres over Railway's private network (`${{Postgres.PGHOST}}`).
- Database: PostgreSQL 18 in production, so tests and local compose use 18 too.
- Prod requires: `KPI365_DB_URL`, `KPI365_DB_ADMIN_USER`, `KPI365_DB_ADMIN_PASSWORD`, `KPI365_APP_DB_PASSWORD`, `KPI365_JWT_PRIVATE_KEY`, `KPI365_JWT_PUBLIC_KEY`, `KPI365_APP_BASE_URL`; optional `KPI365_PLATFORM_OWNER_EMAIL/PASSWORD`, `KPI365_EMAIL_PROVIDER` (`log`|`resend`), `KPI365_EMAIL_FROM`, `KPI365_RESEND_API_KEY`.
- The API trusts `X-Forwarded-*` headers (it sits behind Railway's and Vercel's proxies), so request scheme and client IP are right.
- Login and password-reset requests are rate limited per client IP and per email (Plan 1 deferral): at most 10 attempts per 15 minutes per key → 429 `TOO_MANY_ATTEMPTS`.
- Commits follow the repo's authorship rules.

## Review Focus

1. **A missing or malformed prod variable** (e.g. JWT key pasted without its header lines): the API must fail at start with a message naming the variable, not boot and 500 on every login. Test: Task 1 `prodConfig_missingKey_failsFast` (container run without `KPI365_JWT_PRIVATE_KEY` exits non-zero and logs the name).
2. **Requests through Vercel's proxy:** the refresh cookie must be set (Secure, SameSite=Strict, Path=/api/auth) on the Vercel domain and sent back on refresh. Test: Task 4 smoke `refresh_roundTripsThroughVercel`.
3. **SPA deep links** (`/reviews/<id>`, `/accept-invite?token=…` from an email) must load the app, not a Vercel 404. Test: Task 3 `vercelConfig_spaFallback` and smoke `deepLink_servesApp`.
4. **Brute-force login** from one IP or against one email: blocked after 10 tries for 15 minutes, while other users are unaffected. Test: Task 2 `login_rateLimitedPerEmailAndIp`.
5. **First deploy on an empty database and a redeploy on a filled one:** Flyway runs V1–V4 once, a redeploy changes nothing, and the platform owner is created only once. Test: Task 1 `container_startsTwice_sameDatabase`.

---

### Task 1: Container image and production config

**Files:**
- Create: `backend/Dockerfile`, `backend/.dockerignore`, `backend/railway.json`
- Modify: `backend/src/main/resources/application.properties` (`quarkus.http.port=${PORT:8080}`, `quarkus.http.host=0.0.0.0`, `quarkus.http.proxy.proxy-address-forwarding=true`, `quarkus.http.proxy.allow-x-forwarded=true`, `quarkus.http.proxy.enable-forwarded-host=true`), `backend/docker-compose.yml` (postgres:18-alpine), `support/PostgresTestResource.java` (postgres:18-alpine)
- Test: `scripts/container-check.sh` (runs locally with Docker)

**Interfaces:**
- `Dockerfile`: stage 1 `maven:3.9-eclipse-temurin-21` runs `./mvnw -B -DskipTests package`; stage 2 `eclipse-temurin:21-jre-alpine` copies `target/quarkus-app/`, `USER 1001`, `EXPOSE 8080`, `ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/quarkus-run.jar"]`.
- `railway.json`: builder `DOCKERFILE`, `healthcheckPath` `/q/health/ready`, `healthcheckTimeout` 120, restart policy `ON_FAILURE`.
- `scripts/container-check.sh`: builds the image, starts it against the local compose Postgres with throwaway test env values, waits for `/q/health/ready`, asserts migrations at v4, restarts it and asserts it is still healthy and no second platform owner exists; then runs it without `KPI365_JWT_PRIVATE_KEY` and asserts a non-zero exit with the variable name in the log.

- [ ] **Step 1: Write `scripts/container-check.sh`** (tests `container_startsTwice_sameDatabase`, `prodConfig_missingKey_failsFast`).
- [ ] **Step 2: Run it.** Expected: FAIL (no Dockerfile).
- [ ] **Step 3: Add Dockerfile, .dockerignore, railway.json and the config lines; switch test/compose Postgres to 18.**
- [ ] **Step 4: Run** the script and `./mvnw -B verify`. Expected: both pass on Postgres 18.
- [ ] **Step 5: Commit** `git commit -m "build: Docker image and Railway config for the API"`

---

### Task 2: Login rate limiting

**Files:**
- Create: `auth/LoginRateLimiter.java`
- Modify: `auth/AuthResource.java` (login, forgot-password), `common/ApiExceptionMapper.java` (429 body unchanged shape)
- Test: `auth/LoginRateLimitTest.java`

**Interfaces:**
- `LoginRateLimiter.check(String ip, String normalizedEmail)` throws `ApiException(429, "TOO_MANY_ATTEMPTS", "Too many attempts. Try again in a few minutes.")`; sliding window of 15 minutes, 10 attempts per IP and per email, in memory (single instance, no Redis per spec). Successful login clears the email's counter. Client IP from the forwarded header the proxy sets (`X-Forwarded-For` first hop via Vert.x `remoteAddress()` with forwarding enabled).
- Window and limit configurable (`kpi365.auth.max-attempts=10`, `kpi365.auth.window=PT15M`); tests set a small window.

- [ ] **Step 1: Write failing tests**
```java
@Test void login_rateLimitedPerEmailAndIp()     // 10 bad logins for a@x → 11th 429; b@x from another IP still 401
@Test void login_successClearsEmailCounter()
@Test void forgotPassword_rateLimited()
@Test void windowExpires_allowsAgain()           // small window in test profile
```
- [ ] **Step 2: Run** `./mvnw test -Dtest=LoginRateLimitTest`. Expected: FAIL (no 429).
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `./mvnw -B verify`. Expected: all pass.
- [ ] **Step 5: Commit** `git commit -m "feat: rate limit sign-in and password reset requests"`

---

### Task 3: Vercel configuration

**Files:**
- Create: `frontend/vercel.json`, `frontend/src/vercelConfig.test.ts`

**Interfaces:**
- `vercel.json`: `rewrites` in order: `{ "source": "/api/:path*", "destination": "https://<RAILWAY_DOMAIN>/api/:path*" }` then `{ "source": "/((?!assets/).*)", "destination": "/index.html" }`; `headers`: `X-Content-Type-Options: nosniff`, `Referrer-Policy: strict-origin-when-cross-origin`, `X-Frame-Options: DENY`, long cache for `/assets/*`. `<RAILWAY_DOMAIN>` is the API's public Railway domain the owner provides.
- Vercel project settings (owner, in the dashboard): Root Directory `frontend`, framework Vite, build `npm run build`, output `dist`.

- [ ] **Step 1: Write failing test** `vercelConfig_spaFallback` (file parses; first rewrite sends `/api/` to an `https://…up.railway.app` host; a deep link like `/reviews/abc` maps to `/index.html`; `/assets/x.js` does not).
- [ ] **Step 2: Run** `npm test`. Expected: FAIL (file missing).
- [ ] **Step 3: Write `vercel.json`.**
- [ ] **Step 4: Run** `npm test` and `npm run build`. Expected: pass.
- [ ] **Step 5: Commit** `git commit -m "build: Vercel config with /api rewrite and SPA fallback"`

---

### Task 4: Runbook and smoke test

**Files:**
- Create: `docs/deploy.md`, `scripts/smoke.py`
- Modify: `README.md` (link to the runbook), roadmap (tick Plan 5)

**Interfaces:**
- `docs/deploy.md`: the Railway steps (project, Postgres 18 in SIN, backups, API service from `backend/`, the variable table with `${{Postgres.*}}` references, domain), the Vercel steps, Resend (verify a sending domain, set `KPI365_EMAIL_PROVIDER=resend`, `KPI365_EMAIL_FROM`, `KPI365_RESEND_API_KEY`), how to rotate JWT keys and the platform owner password, how to restore a backup, and what each health check means.
- `scripts/smoke.py BASE_URL` (stdlib only): `health_ready` (`/api` is proxied; checks `/api/auth/refresh` answers 401 JSON, proving the rewrite), `deepLink_servesApp` (`/reviews/x` returns the SPA HTML), `refresh_roundTripsThroughVercel` (signs in with credentials read from env `SMOKE_EMAIL`/`SMOKE_PASSWORD`, checks the `Set-Cookie` attributes, calls refresh with the cookie, gets a new token), `headers_present`. Prints one line per check and exits non-zero on any failure. Credentials come only from the environment of the person running it.

- [ ] **Step 1: Write `scripts/smoke.py`**; run it against the local dev proxy (`http://localhost:5173`). Expected: all checks pass except headers (dev server), which the script reports as skipped for localhost.
- [ ] **Step 2: Write `docs/deploy.md`** and link it from the README.
- [ ] **Step 3: Owner deploys** (Railway variables, Vercel project); then run `python scripts/smoke.py https://<vercel-domain>` with the owner's own credentials in env. Expected: all checks pass.
- [ ] **Step 4: Commit** `git commit -m "docs: deployment runbook and smoke test"`; tick Plan 5 in the roadmap.
