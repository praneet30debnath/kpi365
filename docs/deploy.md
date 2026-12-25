# Deploying KPI365

KPI365 runs as two pieces:

- **API + database on Railway** (Singapore): the `backend/` folder, built from `backend/Dockerfile` on every push to `main`, next to a PostgreSQL 18 service.
- **Web app on Vercel:** the `frontend/` folder. Vercel forwards `/api/*` to the Railway API (`frontend/vercel.json`), so the browser only talks to one domain and the sign-in cookie stays first-party.

No secret lives in this repository. Every value below is set in the Railway or Vercel dashboard.

## Railway

1. **Project:** create an empty project. Add **Database → PostgreSQL** in region Singapore. Under the database's **Backups**, keep a daily schedule. Point-in-time recovery is optional and costs more storage.
2. **API service:** **+ New → GitHub Repo →** this repository. Under **Settings**, set **Root Directory** to `backend` and the region to Singapore. Railway reads `backend/railway.json`, which sets the Dockerfile build, the health check on `/q/health/ready` and restart on failure.
3. **Variables** on the API service:

   | Variable | Value |
   |---|---|
   | `KPI365_DB_URL` | `jdbc:postgresql://${{Postgres.PGHOST}}:${{Postgres.PGPORT}}/${{Postgres.PGDATABASE}}` |
   | `KPI365_DB_ADMIN_USER` | `${{Postgres.PGUSER}}`. Runs the migrations. |
   | `KPI365_DB_ADMIN_PASSWORD` | `${{Postgres.PGPASSWORD}}` |
   | `KPI365_APP_DB_PASSWORD` | a long random password. The migrations create the restricted `kpi365_app` login with it. |
   | `KPI365_JWT_PRIVATE_KEY` | the full PKCS#8 PEM, `-----BEGIN PRIVATE KEY-----` … `-----END PRIVATE KEY-----` |
   | `KPI365_JWT_PUBLIC_KEY` | the matching public key PEM |
   | `KPI365_APP_BASE_URL` | the web app's address, with no trailing slash, e.g. `https://kpi365.vercel.app` |
   | `KPI365_PLATFORM_OWNER_EMAIL`, `KPI365_PLATFORM_OWNER_PASSWORD` | the operator login. It is created on first start only. |
   | `KPI365_EMAIL_PROVIDER` | `log` (emails only appear in the deploy logs) or `resend` |
   | `KPI365_EMAIL_FROM`, `KPI365_RESEND_API_KEY` | needed when the provider is `resend` |

   Generate the key pair on your own machine:
   ```bash
   openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out private.pem
   openssl pkey -in private.pem -pubout -out public.pem
   ```
   If a key is missing, in the wrong format, or the two keys don't match, the API refuses to start and the log names the variable.
4. **Domain:** **Settings → Networking → Generate Domain**, port 8080. Put this domain into `frontend/vercel.json` (the `/api` rewrite) if it changes.

## Vercel

Import the repository. Set **Root Directory** to `frontend` and the preset to **Vite** (the defaults `npm run build` → `dist` are right). No environment variables are needed. After the first deploy, make sure `KPI365_APP_BASE_URL` on Railway matches the Vercel address: invite and reset links use it.

The Hobby plan is for non-commercial use. Move the project to Pro before companies pay for KPI365.

## Email (Resend)

1. In Resend, add and verify a domain you own (DNS records), then create an API key.
2. On Railway, set `KPI365_EMAIL_PROVIDER` to `resend`, `KPI365_EMAIL_FROM` to `KPI365 <no-reply@your-domain>`, and `KPI365_RESEND_API_KEY`. In Railway's single-variable form, type the values without quotes; quotes would become part of the value and Resend would reject the sender.
3. Emails go out through a queue that is retried every 30 seconds, up to 5 attempts, so a short Resend outage only delays them.

## Checking a deployment

```bash
python scripts/smoke.py https://kpi365.vercel.app
SMOKE_EMAIL=… SMOKE_PASSWORD=… python scripts/smoke.py https://kpi365.vercel.app   # also checks sign-in and the cookie
```

`scripts/container-check.sh` builds the API image locally and checks it the way Railway runs it (needs Docker and openssl).

The API's heap is capped at 512 MB (`JDK_JAVA_OPTIONS` in `backend/Dockerfile`); set `JDK_JAVA_OPTIONS` on Railway to change it.

`/q/health/ready` reports **UP** only when both database logins work: `migration`, the admin login that runs Flyway, and `<default>`, the restricted login the API uses for requests.

## Routine tasks

- **Rotate the signing keys:** generate a new pair and replace both variables. Sign-in tokens made with the old key stop working within 15 minutes, but browsers then quietly get new ones with their refresh cookie, so **rotating the keys alone does not end anyone's session.**
- **Sign everyone out** (for example after a suspected leak): in the Postgres service's **Database → Query** run
  ```sql
  update refresh_token set revoked_at = now() where revoked_at is null;
  ```
  Each person has to sign in again within 15 minutes. Do this together with a key rotation if the private key may have leaked.
- **Platform owner password:** the variables only create the account on first start. To change the password later, use **Forgot your password?** on the sign-in page (needs email set up), or update the hash in the database.
- **Restore a backup:** in Railway, open the Postgres service → **Backups**, and restore a snapshot. The API reconnects by itself; redeploy it if its health check stays down.
- **Sign-in limits:** "Too many attempts" after 10 failed sign-ins for one email, or 50 from one address, within 15 minutes. Password-reset requests are counted the same way, separately from sign-ins. Successful sign-ins never count. Counters live in memory and reset when the API restarts.
  - Known gap: the Railway address (`…up.railway.app`) can be called directly, bypassing Vercel, and there the client address can be forged. The per-email limit still applies on every route, so this mainly weakens the per-address limit. Closing it needs a custom domain on Railway kept private behind Vercel, or a secret header only Vercel adds.
