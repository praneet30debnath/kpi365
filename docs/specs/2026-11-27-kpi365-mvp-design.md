# KPI365 — MVP Design

Date: 2026-11-27
Status: Draft for approval

## 1. Intent

KPI365 is a multi-company (multi-tenant) SaaS where companies define KPIs for their employees and managers score their direct reports through a review cycle with multi-level approval and an employee challenge step. The MVP must be cheap to run (Railway + Vercel), keep scores strictly consistent (a submitted/approved score must never be lost or silently overwritten), and serve several companies from day one.

The platform owner onboards companies by hand; there is no public signup or billing in the MVP.

## 2. Goals / Non-goals / Anti-goals

**Goals**
- Multiple companies on one deployment, with hard data isolation between them.
- Company Admin can define KPI templates (fields, marking type, weightage, scoring bands) and assign them by role/department.
- Per-employee targets for numeric KPIs; managers enter actual values; system converts to a score.
- Review cycles with: manager rating → configurable approval chain → employee accept/challenge → dispute resolution → final, locked score.
- Full audit trail of every state change and score edit.
- Running cost of roughly $5–10/month on Railway at early scale (plus Vercel plan, see constraints).

**Non-goals (MVP)**
- Self-service company signup, trials, billing/invoicing.
- Pulling metric values automatically from CRMs / accounting tools.
- SSO (Google/Microsoft/SAML), mobile apps, multi-language UI.
- Advanced analytics; MVP has basic per-cycle reports and CSV export only.
- Redis / any cache service (deferred, see §6).

**Anti-goals (failures even if it "works")**
- Any query path through which one company can see another company's data.
- A score changing after it is FINAL without an auditable record.
- An employee seeing a rating before the approval chain has signed it off.
- Infrastructure cost that grows per tenant (e.g. one DB/schema per company).

## 3. Constraints

- Backend: **Quarkus (JVM mode), Java 21**, deployed on **Railway** (Docker image). Railway's sleep-when-idle (“serverless”) may be enabled.
- Database: **PostgreSQL** on Railway (single instance, single region).
- Frontend: **React** (Vite, TypeScript) deployed on **Vercel**.
  - Note: Vercel Hobby is licensed for non-commercial use only. Once companies pay, upgrade to Vercel Pro (~$20/month). Code is unaffected.
- No Redis at launch.
- Transactional email via a low-cost provider (proposal: Resend free tier, ~3k emails/month).

## 4. Approaches considered

| Option | Trade-off | Decision |
|---|---|---|
| A. Quarkus JVM mode | ~100–150MB idle RAM, ~1s startup (works with sleep-when-idle); smaller community than Spring | **Chosen** |
| B. Spring Boot 3 | Biggest ecosystem/hiring pool; ~300–400MB RAM, 5–10s cold start → ~2× backend cost, slow wake-ups | Rejected for cost |
| C. Quarkus native (GraalVM) | ~50MB RAM; 5–10 min heavy builds, reflection/library pitfalls | Deferred; A can migrate later without code changes |

Database: **Postgres over MongoDB.** Data is strongly relational (tenant → users → reporting hierarchy → templates → fields → cycles → scores), needs transactions and constraints (weights sum to 100, one rating per employee per cycle), and weighted aggregation is natural in SQL. MongoDB on Railway is also a self-run container with no cost advantage and typically higher RAM.

Multi-tenancy: **shared schema with `company_id` on every tenant row + Postgres Row-Level Security**. Schema-per-tenant / DB-per-tenant rejected: higher RAM/cost and migration pain at 50+ tenants.

Frontend host: user chose **Vercel** (Cloudflare Pages was offered as the free commercial alternative).

### CAP position
Single Postgres primary in one region ⇒ the system is effectively **CP**: strong consistency, with brief unavailability if the DB restarts. This is correct for the domain: scores, approvals and disputes must never diverge or be lost; a few minutes of downtime is acceptable. All workflow transitions run inside DB transactions with optimistic locking (version column) to prevent two approvers/editors racing. When Redis is introduced later it is **cache only, never source of truth**, with tenant-prefixed keys.

## 5. Domain model

### Roles
- **Platform Owner** — operator of KPI365. Creates/suspends companies, creates a company's first Admin. Not a member of any company.
- **Company Admin (HR)** — manages employees and reporting lines, KPI templates, cycles, company settings; resolves disputes. Can also be someone's manager.
- **Manager** — any employee with direct reports. Sets targets, enters actuals/ratings for direct reports, approves ratings when they are in an approval chain.
- **Employee** — sees own targets and (after approval) own rating; accepts or challenges.

A user belongs to exactly one company. "Manager" is derived from the reporting hierarchy (has ≥1 direct report), not a separately assigned role. Admin is a flag.

### Core entities (all tenant tables carry `company_id`)
- `company` — name, status (active/suspended), settings: `approval_levels` (0–3, default 2), `challenge_window_days` (default 7).
- `user` — email (unique globally), name, password hash, `is_admin`, `manager_id` (self-FK, nullable), `role_title`, `department`, status (invited/active/deactivated).
- `kpi_template` — name, applies-to rule (role_title and/or department), status (draft/published). Published templates are immutable; editing creates a new version.
- `kpi_field` — template_id, name, description, `type` (RATING_1_5 | YES_NO | NUMERIC), `unit` (INR | PERCENT | COUNT | HOURS | custom label; NUMERIC only), `weight` (percent), `direction` (HIGHER_BETTER | LOWER_BETTER; NUMERIC only), `bands` (NUMERIC only, see §5.1). DB/service constraint: weights of a published template sum to exactly 100.
- `review_cycle` — name (e.g. "Q1 2027"), start/end dates, `target_lock_date`, rating deadline, status (DRAFT → OPEN → CLOSED). Snapshot of company settings taken when the cycle opens. At most one OPEN cycle per company.
- `review` — one per (cycle, employee). Holds the template version used, the rater (nullable until assigned), workflow state, `targets_acknowledged_at`, `challenge_used` (per round, reset on reopen), computed final score, status flag CANCELLED (employee deactivated), `version` for optimistic locking.
- `review_item` — one per (review, field): target (NUMERIC), actual value / rating / yes-no, computed field score (1–5), manager comment.
- `approval_step` — review_id, sequence, approver_user_id, decision (PENDING/APPROVED/SENT_BACK), comment, decided_at.
- `dispute` — review_id, employee reason, skip-level input (comment), admin decision (UPHELD/REVISED), resolution comment.
- `audit_event` — every state transition and score change: actor, before/after JSON, timestamp. Append-only.

### 5.1 Scoring
- RATING_1_5 → score = rating.
- YES_NO → yes = 5, no = 1.
- NUMERIC → achievement = actual ÷ target (HIGHER_BETTER) or target ÷ actual (LOWER_BETTER; actual of 0 ⇒ treated as maximum achievement). Achievement is mapped to 1–5 through the field's bands, e.g. `≥100% → 5, 90–99.99% → 4, 75–89.99% → 3, 50–74.99% → 2, <50% → 1`. Admin edits bands per field; this default is pre-filled.
- Review final score = Σ(field score × weight) ÷ 100, displayed to 1 decimal on a 5-point scale.
- Scores are computed server-side only; the client never sends a score for NUMERIC/YES_NO fields.

### 5.2 Template assignment
When a cycle opens, each active employee gets a `review` using the published template matching their role_title/department (most specific match wins: role+department > role > department). Employees with no matching template are listed for the Admin to resolve; Admin can override the template for an individual review before ratings start.

## 6. Review workflow

```
DRAFT ──manager submits──▶ IN_APPROVAL ──all approve──▶ RATED ──employee accepts / window expires──▶ FINAL
  ▲                            │                          │
  └──────approver sends back───┘                          └─employee challenges─▶ DISPUTED ──admin decides──▶ FINAL
```

- **Target window:** from cycle open until `target_lock_date`, the rater (or Admin via CSV) sets per-employee targets. The employee sees them and clicks "Acknowledge" (recorded; non-blocking — not acknowledging never stops the flow). On `target_lock_date` targets freeze. After that only an Admin can change a target, with a mandatory reason, audited.
- **DRAFT:** manager enters actuals/ratings (form or CSV upload of actuals) and comments; editable freely.
- **IN_APPROVAL:** approval chain built at submit time = the rater's manager, then that person's manager, up to `approval_levels` steps. Missing levels (top of org) are skipped; if `approval_levels` = 0 or no approvers exist, review goes straight to RATED. Approvals are sequential. An approver can APPROVE or SEND BACK (comment required) — send back returns the review to DRAFT and resets all steps. Approvers cannot edit scores.
- **RATED:** first point the employee can see the rating and comments. Employee may ACCEPT or CHALLENGE (reason required) within `challenge_window_days`. No action by the deadline ⇒ auto-FINAL (scheduled job).
- **DISPUTED:** the employee's skip-level (rater's manager) is asked for an input comment (optional, non-blocking). A Company Admin decides: UPHOLD (score unchanged) or REVISE (Admin edits item values; score recomputed). Then FINAL. One challenge per review.
- **FINAL:** locked. Any later change only via Admin "reopen" with mandatory reason, fully audited, allowed only while the cycle is OPEN. Reopen returns to DRAFT and runs the full flow again (new approval chain, new challenge window, challenge allowed again). While reopened, the employee sees "under revision" and not the old or new score until RATED again.
- Every transition: single DB transaction, optimistic-lock check, `audit_event` row, email notification to the next actor.

### 6.1 Conflict-of-interest rule
Nobody can act on, or see through Admin/report features, a review where they are the **employee**. An Admin also cannot decide a dispute where they are the rater or an approver. Admin lists, reports and exports exclude the viewer's own review (they see it only via "My Reviews"). If no eligible Admin exists to decide a dispute, the Admin queue shows it as blocked; the Platform Owner's only remedy is granting the Admin flag to another user in that company (no cross-tenant review editing in the MVP).

### 6.2 Visibility
- Employee: own reviews, all cycles (subject to the RATED visibility rule).
- Manager: read-only view of reviews for everyone in their subtree (direct and indirect reports), with the same RATED visibility rule for scores of reviews they don't rate or approve; editable only where they are rater. Can export a CSV for their subtree.
- Approver / skip-level dispute input: the review they are acting on.
- Admin: all reviews in the company except their own.

### 6.3 Cycle rules and edge cases
- Rating deadline triggers reminder emails and an "overdue" flag on the Admin overview; it does not block or auto-submit.
- A cycle can be CLOSED only when every non-cancelled review is FINAL. CLOSED cycles are read-only (no reopen).
- **No rater at cycle open** (no manager or inactive manager): review goes to a "needs a rater" list; Admin assigns a rater (any active user except the employee) or excludes the employee from the cycle.
- **Hierarchy changes mid-cycle:** rater fixed at cycle open; approval chain computed at submit time from the current hierarchy. Admin can reassign the rater of a DRAFT review.
- **Joiners mid-cycle:** Admin can add a single review for a new employee to the OPEN cycle.
- **Employee deactivated:** their in-progress review becomes CANCELLED (kept for audit).
- **Approver deactivated while pending:** that step moves to the next person up the hierarchy; if none, the step is skipped.

## 7. Architecture

```
React SPA (Vercel)  ──HTTPS/JSON──▶  Quarkus API (Railway)  ──JDBC──▶  Postgres (Railway)
                                         │
                                         └──▶ Email provider (Resend)
```

- **Backend:** Quarkus REST (RESTEasy Reactive + Jackson), Hibernate ORM with Panache, Flyway migrations, SmallRye JWT, Quarkus Scheduler, Hibernate Validator. Single deployable.
- **Tenant isolation:** `company_id` taken from the authenticated JWT only (never from request params). Each request sets `SET LOCAL app.company_id = ?` in the transaction; RLS policies on every tenant table filter by it. Application queries also filter explicitly (defence in depth). Platform Owner endpoints use a separate DB role that bypasses RLS and live under `/platform/*`.
- **Auth:** email + password (bcrypt). Short-lived access JWT (15 min) + refresh token (7 days, stored hashed in DB, rotated). Invite / password-reset via emailed single-use token (48h expiry).
- **Background jobs:** Quarkus Scheduler inside the API process (auto-finalize expired RATED reviews, deadline reminder emails). Jobs must be idempotent since sleep-when-idle may delay them; on wake, overdue work is caught up. Email sending goes through a Postgres outbox table processed by the scheduler (no Redis needed).
- **Caching:** none at launch. Read paths go through a service layer so a cache can be added later without touching controllers.
- **Frontend:** React + Vite + TypeScript, React Router, TanStack Query for server state, a component library (builder's choice). Role-aware navigation: Platform, Admin, Manager (My Team, Approvals), Employee (My Reviews).
- **CSV:** employee import (name, email, role_title, department, manager_email, is_admin), target import and actuals import (employee_email, field name, value). Import validates the whole file and reports row errors before committing anything.

## 8. MVP screens

- Platform: company list, create company + first Admin, suspend.
- Admin: employees (list, add, CSV import, edit manager), KPI templates (builder with weight-sum check and bands editor, publish), cycles (create, open, close, progress overview), disputes queue, company settings, reports (per-cycle scores table + CSV export).
- Manager: my team in current cycle (status per report, whole subtree), set targets, rate (form + CSV actuals), approvals inbox, team CSV export.
- Employee: my current targets (acknowledge), my ratings across cycles (visible from RATED), accept/challenge.
- Admin additionally: "needs a rater" list, add a single review to an open cycle.
- All: login, invite acceptance / set password, forgot password.

## 9. Testing & ops

- Tests: workflow state machine and scoring unit-tested exhaustively; integration tests against real Postgres (Testcontainers / Quarkus Dev Services) including an RLS cross-tenant leak test.
- Railway: API service + Postgres service; daily Postgres backup (Railway backups or a scheduled `pg_dump`).
- Config via env vars.
- **API routing:** the React app calls `/api/*` on its own Vercel domain; a Vercel rewrite proxies to the Railway API. This makes the refresh-token httpOnly cookie first-party (`SameSite=Strict`, `Secure`) on any domain, including `*.vercel.app`, so no third-party cookie problems and no CORS. A custom domain can be added later without changing code.

## 10. Decisions to review

- Employee role added (user's spec had Admin + Manager only).
- Approvers can approve/send back but not edit scores.
- Dispute decided by Company Admin (HR); skip-level gives non-blocking input.
- Approval levels configurable 0–3 (default 2: rater's manager, then rater's skip-level); approvals sequential.
- Challenge window 7 days, then auto-final; one challenge per review.
- YES_NO maps to 5/1; default band thresholds as in §5.1.
- No Redis; Postgres outbox for email; Resend for email.
- Refresh-token auth scheme; email-only login; refresh token in httpOnly cookie, API proxied via Vercel rewrites.
- Target window with non-blocking employee acknowledgement and a lock date (user approved).
- Visibility model in §6.2: managers see their whole subtree (user approved).
- Conflict-of-interest rule (§6.1); no Platform Owner cross-tenant dispute resolution.
- Cycle rules (§6.3): deadline = reminders only; close only when all FINAL; one OPEN cycle at a time; no reopen after close.
- Reopen runs the full flow again with a fresh challenge.
- No-rater, joiner, leaver and deactivated-approver handling as in §6.3.

## 11. Left to the builder

Package layout, UI component library and styling, exact API shapes, CSV column names beyond those listed, email templates, report layout, logging/monitoring setup.
