# KPI365

KPI scoring for companies: Admins define KPI templates (fields, marking types, weights, score bands), managers set targets and rate their reports, ratings go up an approval chain, and employees accept or challenge before the score is final.

- `backend/` — Quarkus (Java 21) REST API on PostgreSQL with row-level security per company.
- `frontend/` — React + TypeScript single-page app (Vite, Mantine, TanStack Query), light and dark themes.
- `docs/` — design spec and build plans.

## Run it locally

You need JDK 21, Docker, and Node 20.

1. Start the database:
   ```bash
   cd backend
   docker compose up -d
   ```
2. Start the API (http://localhost:8080). The platform owner account is created from these variables on first start:
   ```bash
   export KPI365_PLATFORM_OWNER_EMAIL=owner@example.com
   export KPI365_PLATFORM_OWNER_PASSWORD=choose-a-password
   ./mvnw quarkus:dev
   ```
   In dev mode emails are not sent; invite and reset links are printed in this terminal.
3. Start the web app (http://localhost:5173), which forwards `/api` to the API:
   ```bash
   cd frontend
   npm install
   npm run dev
   ```
4. Sign in as the platform owner, create a company with its first Admin, and open the invite link from the API log to set the Admin's password.

## Deploy

The API and database run on Railway, the web app on Vercel. See [docs/deploy.md](docs/deploy.md).

## Tests

```bash
cd backend && ./mvnw verify      # API, against a real PostgreSQL in Docker
cd frontend && npm test          # web app, with the API mocked
```
