# KPI365 Plan 4: React Frontend

**Goal:** A working web app on top of the Plan 1–3 API, so every role can sign in and do their part of a review cycle in the browser: Platform Owner onboards companies, Admins manage people, templates, cycles, disputes and reports, managers set targets, rate and approve, employees acknowledge, accept or challenge.

**Architecture:** A Vite + React + TypeScript single-page app in `frontend/`. It calls `/api/*` on its own origin (a Vite dev proxy now, a Vercel rewrite in Plan 5), so the refresh-token cookie stays first-party. The access token lives in memory only; a small fetch client refreshes it once on 401 and retries. Server state goes through TanStack Query; every screen is a thin view over the API, and the server stays the only place scores and permissions are decided. One review page serves every role and shows only the actions the API's `viewerRoles` and `state` allow.

**Tech Stack:** Node 20, Vite 5, React 18, TypeScript 5, React Router 6, TanStack Query 5, Mantine 7 (core, hooks, notifications), @fontsource (Bricolage Grotesque, Instrument Sans), Vitest 2, React Testing Library 16, MSW 2 (API mocks in tests), jsdom.

**Spec:** `docs/specs/2026-11-27-kpi365-mvp-design.md` (§7 frontend, §8 screens, §6.2 visibility, §9 API routing). Roadmap: `docs/plans/2026-11-27-kpi365-roadmap.md`. API: Plans 1–3 (`docs/plans/`).

## Global Constraints

- All requests go to relative `/api/...` with `credentials: 'include'`. No API base URL in the bundle, no CORS.
- The access token is kept in memory only (never `localStorage`/`sessionStorage`); on reload the app calls `POST /api/auth/refresh` to get a session from the httpOnly cookie.
- On a 401 the client calls refresh once (one shared in-flight refresh for concurrent requests), retries the request once, and on a second failure clears the session and goes to `/login`.
- Errors from the API are `{code, message, details?}`; the UI shows `message`, and for `details` with `row` (CSV) or `fieldId` (marks) shows them next to the row or field.
- The UI never computes or sends a score; it shows what the API returns. Fields the API leaves out (hidden marks) render as "Hidden until approved" or are not rendered, never as 0.
- Every write button is disabled while its request is in flight. On 409 `STALE_VERSION` the UI shows "Someone else changed this; it has been reloaded" and refetches.
- Writes send the `rowVersion` (or `version` for users) from the last read.
- Dates are `YYYY-MM-DD` strings sent and shown as-is; timestamps are shown in the browser's local time.
- Navigation by role: Platform Owner sees only Platform. Everyone in a company sees My reviews, My team, Approvals. Admins also see Employees, Templates, Cycles, Disputes, Settings. The API stays the authority; hiding a menu is convenience only.
- Package versions pinned exactly in `package.json`; `package-lock.json` committed.
- No new backend endpoints in this plan. If a screen needs one, use what exists and record the gap.

## Design System

The product is a review tool people open a few times a quarter to do something consequential: set a target, give a score, sign off, or see their own result. The design should feel calm, exact and trustworthy, and make the 1–5 score and "where is this review now" impossible to misread.

- **Colour tokens** (CSS variables via Mantine theme; both schemes defined):
  - Light: ink `#1B2440` (text), surface `#F7F8FB` (page), panel `#FFFFFF`, line `#E2E6EF`, primary ultramarine `#3A4BD6`, marigold `#E59A00` (needs your action / pending).
  - Dark: ink `#E6E9F2`, surface `#0F1424` (navy, not neutral black), panel `#161C30`, line `#28324D`, primary `#8C98FF`, marigold `#F6B93B`.
  - Score scale 1→5: `#D64545`, `#E9813A`, `#D9B21F`, `#5FB35D`, `#22916F` (each paired with its number, never colour alone).
- **Type:** Bricolage Grotesque (headings and score numerals, 600–700) and Instrument Sans (body and UI, 400–600), self-hosted through `@fontsource` packages. Scale 13 / 15 / 18 / 24 / 32 px, body line-height 1.55, tabular numerals for scores, weights and money. Sentence case everywhere; no all-caps labels.
- **Layout:** left sidebar nav (collapses to a header menu under 768px), content left-aligned with a 1120px max width. Tables for lists of people; panels only where content is a unit. Radius by hierarchy: 12px panels, 8px inputs and buttons, full pill for state badges.
  ```
  ┌──────────┬─────────────────────────────────────────────┐
  │ KPI365   │  Asha Rao · Q1 2027            [Rated]     │
  │          │  Draft ── In approval ── ●Rated ── Final    │
  │ My       ├───────────────────────────────┬─────────────┤
  │ reviews  │  Revenue      ₹8.5L / ₹10L    │  Your move  │
  │ My team  │  ▮▮▮▯▯  3                     │  Accept     │
  │ Approvals│  Teamwork     ▮▮▮▮▯  4        │  Challenge  │
  │ …        │                               │  by 4 Apr   │
  └──────────┴───────────────────────────────┴─────────────┘
  ```
- **Signature elements:** `ScoreMeter` (five segments filled up to the score, coloured from the score scale, numeral beside it) used for every field score and final score; `LifecycleTrack` (the real sequence Draft → In approval → Rated → Final, with Disputed as a branch) at the top of every review. These are the memorable things; everything else stays quiet.
- **Motion:** one orchestrated moment — when a review moves state, the track's progress line slides to the new step and the score meters fill segment by segment (this is also the moment an employee first sees their result). Otherwise motion only answers actions: drawers and modals slide/fade (200ms), notifications slide in, route changes cross-fade (120ms). Everything is disabled under `prefers-reduced-motion: reduce`.
- **Theme:** light, dark, or follow the system, from a toggle in the header; the choice is remembered in the browser (Mantine `localStorageColorSchemeManager`; storage failures fall back to system).
- **Quality floor:** keyboard focus visible on everything, WCAG AA contrast for text in both schemes, works down to 360px wide, empty states say what to do next.

## Review Focus

1. **Access token expiring mid-session with several requests in flight:** exactly one refresh call, all requests retried, user stays on the page; if refresh fails, back to login without a loop. Test: Task 2 `client_concurrent401_singleRefresh`, `client_refreshFails_logsOut`.
2. **Employee opening their review before it is approved** (fields missing from the response): the page shows the state and targets, no marks or score, and does not crash. Test: Task 8 `reviewPage_employeeBeforeRated_noMarks`.
3. **Two people editing the same thing** (409 `STALE_VERSION`): a clear notice and a refetch, no silent loss of the error. Test: Task 8 `marks_staleVersion_showsNoticeAndRefetches`.
4. **CSV upload with bad rows** (422 `CSV_INVALID` with row details): every bad row is listed with its row number and message, and nothing claims success. Test: Task 5 `importCsv_rowErrors_listed`.
5. **Double click on an action button** (approve, submit, publish): one request only. Test: Task 9 `approve_doubleClick_oneRequest`.

---

## File Structure

```
frontend/
  package.json, package-lock.json, tsconfig.json, vite.config.ts, index.html, .gitignore
  src/
    main.tsx                  providers (Mantine, Query, Router, Auth)
    App.tsx                   routes + role guard
    api/client.ts             fetch wrapper, ApiError, token, refresh-once
    api/types.ts              API response types (mirrors the Java records)
    api/hooks.ts              TanStack Query hooks per endpoint group
    auth/AuthContext.tsx      session state, login, logout, boot refresh
    auth/LoginPage.tsx, AcceptInvitePage.tsx, ForgotPasswordPage.tsx, ResetPasswordPage.tsx
    layout/AppShell.tsx       header, role-aware nav
    components/ErrorAlert.tsx, CsvUpload.tsx, StateBadge.tsx, ConfirmButton.tsx
    platform/CompaniesPage.tsx
    admin/EmployeesPage.tsx, EmployeeForm.tsx
    admin/TemplatesPage.tsx, TemplateEditPage.tsx, FieldEditor.tsx
    admin/CyclesPage.tsx, CyclePage.tsx, SettingsPage.tsx, DisputesPage.tsx, ReportPage.tsx
    reviews/ReviewPage.tsx    one page, role-aware sections
    reviews/TargetsSection.tsx, MarksSection.tsx, ApprovalsSection.tsx, OutcomeSection.tsx
    reviews/MyReviewsPage.tsx, TeamPage.tsx, ApprovalsPage.tsx
  test/
    setup.ts                  RTL + MSW server + jsdom polyfills
    server.ts                 MSW handlers shared by tests
    render.tsx                renderWithProviders(ui, {route, user})
  src/**/*.test.tsx           tests live next to the code
```

---

### Task 1: Scaffold

**Files:**
- Create: everything under `frontend/` listed above for config, `src/main.tsx`, `src/App.tsx`, `test/setup.ts`, `test/server.ts`, `test/render.tsx`
- Modify: root `.gitignore` already ignores `node_modules/`; add `frontend/dist/`

**Interfaces:**
- Produces: `vite.config.ts` with `server.proxy['/api'] = 'http://localhost:8080'` (port 5173, matching the backend's `kpi365.app-base-url`) and Vitest config (`environment: 'jsdom'`, `setupFiles: ['test/setup.ts']`). npm scripts `dev`, `build` (`tsc -b && vite build`), `test` (`vitest run`), `lint` (`tsc --noEmit`).
- `renderWithProviders(ui: ReactElement, opts?: { route?: string; session?: SessionView | null })` → RTL render result; wraps MantineProvider, a fresh QueryClient (no retries), MemoryRouter, AuthProvider seeded with `session`.
- `test/server.ts` exports an MSW `server`; tests add handlers with `server.use(...)`.
- `src/theme.ts`: Mantine theme from the Design System tokens (both schemes, fonts, radius, focus ring); `src/styles.css` for the CSS variables and the reduced-motion rule.
- `components/ThemeToggle.tsx`: light / dark / system segmented control.

- [ ] **Step 1: Create the project files and install** exact versions (`npm install`), commit `package-lock.json`.
- [ ] **Step 2: Write failing test `src/App.test.tsx`**
```tsx
test('app_noSession_showsLogin')     // refresh → 401: renders "Sign in" heading at /
test('themeToggle_switchesScheme')   // choosing Dark sets data-mantine-color-scheme="dark" on <html>
```
- [ ] **Step 3: Run** `npm test`. Expected: FAIL (App/AuthProvider missing).
- [ ] **Step 4: Implement** minimal `App` with a `/login` route and redirect when there is no session.
- [ ] **Step 5: Run** `npm test` and `npm run build`. Expected: PASS; build writes `dist/`.
- [ ] **Step 6: Commit** `git commit -m "feat: frontend scaffold with Vite, React, Mantine and tests"`

---

### Task 2: API client and sign-in

**Files:**
- Create: `api/client.ts`, `api/types.ts` (auth types), `auth/AuthContext.tsx`, `auth/LoginPage.tsx`, `components/ErrorAlert.tsx`
- Test: `api/client.test.ts`, `auth/LoginPage.test.tsx`

**Interfaces:**
- Produces:
  - `class ApiError extends Error { status: number; code: string; details?: unknown[] }`
  - `api<T>(path: string, init?: { method?: string; body?: unknown; raw?: BodyInit; contentType?: string }): Promise<T>` — JSON in/out, `Authorization: Bearer <token>` when set, 204 → `undefined`, non-2xx → `ApiError` (falls back to code `HTTP_<status>` when the body isn't the error JSON).
  - `setAccessToken(t: string | null)`, `onSessionLost(cb)`; refresh via `POST /api/auth/refresh` → `SessionView {accessToken, user}`.
  - `downloadFile(path: string, filename: string)` (authenticated fetch → blob → save), used by CSV exports.
  - `useAuth(): { user: UserView | null; booting: boolean; login(email, password): Promise<void>; logout(): Promise<void> }`. `UserView {id, name, email, companyId, isAdmin, isPlatform}`.
  - `/login` page: email + password, shows `ErrorAlert` on failure, on success goes to `/platform` (platform owner) or `/reviews/mine`.

- [ ] **Step 1: Write failing tests**
```ts
test('client_sendsBearerAndParsesJson')
test('client_errorBody_becomesApiError')        // 409 {code:'STALE_VERSION'} → err.code
test('client_401_refreshesOnceAndRetries')
test('client_concurrent401_singleRefresh')       // 3 parallel calls → refresh handler hit once
test('client_refreshFails_logsOut')              // onSessionLost called, original call rejects
test('login_success_redirectsToMyReviews')
test('login_badPassword_showsMessage')
test('login_platformOwner_goesToPlatform')
```
- [ ] **Step 2: Run** `npm test`. Expected: FAIL.
- [ ] **Step 3: Implement.** Keep the in-flight refresh as one shared promise.
- [ ] **Step 4: Run** `npm test`. Expected: PASS.
- [ ] **Step 5: Commit** `git commit -m "feat: API client with token refresh and sign-in"`

---

### Task 3: Invite, forgot and reset password

**Files:**
- Create: `auth/AcceptInvitePage.tsx`, `auth/ForgotPasswordPage.tsx`, `auth/ResetPasswordPage.tsx`
- Test: `auth/PasswordPages.test.tsx`

**Interfaces:**
- Consumes: `POST /api/auth/accept-invite {token, password}` (returns a session → signed in), `POST /api/auth/reset-password {token, password}` (204 → "Password changed, sign in" and go to `/login`), `POST /api/auth/forgot-password {email}` (always 204).
- Produces routes `/accept-invite?token=`, `/reset-password?token=`, `/forgot-password`; password field min 8 chars with a confirm field; missing token shows "This link is incomplete".

- [ ] **Step 1: Write failing tests**
```tsx
test('acceptInvite_setsPassword_andSignsIn')
test('acceptInvite_expiredToken_showsMessage')   // 400 from API → its message
test('passwords_mustMatch')
test('forgotPassword_alwaysShowsCheckYourEmail')
test('reset_success_goesToLogin')
test('reset_missingToken_showsIncompleteLink')
```
- [ ] **Step 2: Run** `npm test`. Expected: FAIL.
- [ ] **Step 3: Implement.** If an endpoint's actual response differs from the above, follow the API and record it in the ledger.
- [ ] **Step 4: Run** `npm test`. Expected: PASS.
- [ ] **Step 5: Commit** `git commit -m "feat: invite acceptance and password reset pages"`

---

### Task 4: App shell and Platform screens

**Files:**
- Create: `layout/AppShell.tsx`, `platform/CompaniesPage.tsx`, `components/StateBadge.tsx`, `components/ConfirmButton.tsx`, `components/ScoreMeter.tsx`, `components/LifecycleTrack.tsx`
- Modify: `App.tsx` (protected routes, role guard)
- Test: `layout/AppShell.test.tsx`, `platform/CompaniesPage.test.tsx`

**Interfaces:**
- Produces:
  - `<RequireRole role="platform" | "admin" | "member">` — redirects to the user's home when the role doesn't match.
  - Nav per Global Constraints; header shows name, company-less for platform, and Sign out.
  - `/platform`: table of `GET /api/platform/companies` (name, status, users, created), "New company" form (`name, adminName, adminEmail` → `POST`), Suspend / Reactivate with confirm, "Add admin" (`POST /{id}/admins {userId}`, user id pasted for now; ledger the gap if a user lookup is needed).
  - `ConfirmButton` asks once in a Mantine modal before calling `onConfirm`.
  - `ScoreMeter({ score: number | null, size?: 'sm' | 'lg', label?: string })`: five segments, filled = round down of the score, the last partly filled for decimals (final score 3.6 → three full, fourth 60%); `null` renders "Hidden until approved" or "Not scored yet" per a `hiddenReason` prop; `aria-label="Score 3.6 out of 5"`.
  - `LifecycleTrack({ state, round })`: steps Draft, In approval, Rated, Final; DISPUTED shows a branch marker between Rated and Final; CANCELLED shows a muted "Excluded" track; the current step is announced with `aria-current="step"`.

- [ ] **Step 1: Write failing tests**
```tsx
test('nav_employee_seesOnlyMemberLinks')
test('nav_admin_seesAdminLinks')
test('nav_platform_seesOnlyPlatform')
test('requireRole_nonAdmin_redirectedFromAdminPage')
test('companies_createShowsInTable')
test('companies_suspendAsksFirst')
test('scoreMeter_partialSegment_andAriaLabel')
test('scoreMeter_null_showsHiddenText')
test('lifecycleTrack_marksCurrentStep')
test('lifecycleTrack_disputedBranch')
```
- [ ] **Step 2: Run** `npm test`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `npm test`. Expected: PASS.
- [ ] **Step 5: Commit** `git commit -m "feat: app shell with role-based navigation and platform screens"`

---

### Task 5: Employees (Admin)

**Files:**
- Create: `admin/EmployeesPage.tsx`, `admin/EmployeeForm.tsx`, `components/CsvUpload.tsx`, `api/hooks.ts` (users section)
- Test: `admin/EmployeesPage.test.tsx`

**Interfaces:**
- Consumes: `GET /api/users?status=`, `POST /api/users`, `PATCH /api/users/{id}` (`version` required; null clears), `POST /{id}/deactivate`, `POST /{id}/resend-invite`, `POST /api/users/import` (`text/csv`, `{created}`; 422 `CSV_INVALID` details `{row, column, message}`, `CSV_HEADER`).
- Produces:
  - Table: name, email, role, department, manager, status, reports; filter by status; Add / Edit in a drawer (`EmployeeForm`: name, email (create only), roleTitle, department, manager (select from the list), isAdmin).
  - `CsvUpload({ endpoint, onDone, help })`: file picker, posts the bytes with `text/csv`, shows a success count or a table of row errors.

- [ ] **Step 1: Write failing tests**
```tsx
test('employees_listed')
test('addEmployee_postsAndRefreshes')
test('editManager_sendsVersion')
test('editStale_showsReloadNotice')             // 409 STALE_VERSION
test('deactivate_asksFirst')
test('importCsv_success_showsCount')
test('importCsv_rowErrors_listed')              // rows 3 and 5 with messages
```
- [ ] **Step 2: Run** `npm test`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `npm test`. Expected: PASS.
- [ ] **Step 5: Commit** `git commit -m "feat: employee management and CSV import screens"`

---

### Task 6: KPI templates (Admin)

**Files:**
- Create: `admin/TemplatesPage.tsx`, `admin/TemplateEditPage.tsx`, `admin/FieldEditor.tsx`; templates section of `api/hooks.ts` and `api/types.ts`
- Test: `admin/Templates.test.tsx`

**Interfaces:**
- Consumes: `/api/templates` (list, create, get, PATCH, DELETE), `PUT /{id}/fields {rowVersion, fields}`, `POST /{id}/publish {rowVersion}`, `/new-version`, `/archive`, `GET /coverage`, `POST /{id}/preview-score`.
- Produces:
  - List grouped by status with version numbers; coverage panel listing people with no template.
  - Editor for a DRAFT: name, role, department; field rows (name, description, type, unit + custom label for NUMERIC, direction, weight, four band inputs prefilled 100/90/75/50), add/remove/reorder; live weight total badge (green at exactly 100); Save fields; Publish (disabled until total is 100). Published versions open read-only with "New version" and "Archive".
  - Preview panel: one input per field (rating 1–5, yes/no, actual + target) → `preview-score` → per-field achievement and score, final score.

- [ ] **Step 1: Write failing tests**
```tsx
test('createTemplate_opensEditor')
test('weightTotal_showsAndBlocksPublish')       // 60 + 30 → "90 / 100", Publish disabled
test('saveFields_sendsAllFields')
test('publish_conflict_showsServerMessage')     // 409 TEMPLATE_KEY_CONFLICT
test('published_isReadOnly_withNewVersion')
test('preview_showsServerScores')
test('coverage_listsUncovered')
```
- [ ] **Step 2: Run** `npm test`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `npm test`. Expected: PASS.
- [ ] **Step 5: Commit** `git commit -m "feat: KPI template builder with weights, bands and score preview"`

---

### Task 7: Cycles and settings (Admin)

**Files:**
- Create: `admin/CyclesPage.tsx`, `admin/CyclePage.tsx`, `admin/SettingsPage.tsx`; cycles section of hooks/types
- Test: `admin/Cycles.test.tsx`

**Interfaces:**
- Consumes: `/api/cycles` (create, list, get, PATCH, DELETE, `/open`, `/close`, `/overview`, `/reviews?state=&needsRater=&needsTemplate=`, `POST /reviews {employeeId}`, `/targets/import?reason=`), `PUT /api/reviews/{id}/rater|template`, `POST /api/reviews/{id}/exclude`, `GET/PATCH /api/company/settings`.
- Produces:
  - Cycles list + create form (name and the four dates).
  - Cycle page: dates and status; Open / Close buttons (Close shows `REVIEWS_NOT_FINAL` as "N reviews are not final yet" with links); overview counts; reviews table with filters (state, needs rater, needs template) linking to `/reviews/{id}`; row actions Assign rater, Assign template, Exclude (reason); "Add joiner"; target CSV upload (asks for a reason when the lock date has passed).
  - Settings: approval levels (0–3) and challenge window (1–60 days).

- [ ] **Step 1: Write failing tests**
```tsx
test('createCycle_badDates_showsServerMessage')
test('openCycle_showsReviews')
test('closeCycle_notFinal_explains')
test('needsRaterFilter_andAssignRater')
test('targetImport_afterLock_asksForReason')
test('settings_saveLevels')
```
- [ ] **Step 2: Run** `npm test`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `npm test`. Expected: PASS.
- [ ] **Step 5: Commit** `git commit -m "feat: review cycle and company settings screens"`

---

### Task 8: Review page: targets and marks

**Files:**
- Create: `reviews/ReviewPage.tsx`, `reviews/TargetsSection.tsx`, `reviews/MarksSection.tsx`; review section of hooks/types
- Test: `reviews/ReviewPage.test.tsx`

**Interfaces:**
- Consumes: `GET /api/reviews/{id}` → `ReviewView` (fields absent when hidden; `viewerRoles` ⊂ EMPLOYEE, RATER, APPROVER, SKIP_LEVEL, ANCESTOR, ADMIN), `PUT /targets {rowVersion, targets:[{fieldId,target}], reason?}`, `POST /acknowledge-targets`, `PUT /marks {rowVersion, items:[{fieldId, rating?|yes?|actual?, comment?}]}`, `POST /submit {rowVersion}`.
- Produces:
  - Header: employee, cycle, state badge, rater, final score (only if present). For EMPLOYEE in DRAFT/IN_APPROVAL: "Your rating is being prepared" banner.
  - Targets: numeric fields with targets; editable for RATER (DRAFT) and ADMIN (reason box when the lock date has passed, i.e. the API answers `REASON_REQUIRED`); EMPLOYEE sees Acknowledge (or "Acknowledged on …").
  - Marks: editable form for RATER in DRAFT (rating 1–5 segmented control, yes/no switch, actual number, comment); per-field score from the response; errors with `fieldId` shown under that field; Save and Submit (Submit shows `MARKS_INCOMPLETE` fields).
  - Read-only marks table for everyone else when present.

- [ ] **Step 1: Write failing tests**
```tsx
test('reviewPage_employeeBeforeRated_noMarks')   // response without actual/score/finalScore → banner, targets shown
test('reviewPage_employeeRated_seesScores')
test('rater_savesMarks_showsServerScore')
test('marks_fieldError_shownUnderField')         // 400 RATING_OUT_OF_RANGE details[fieldId]
test('marks_staleVersion_showsNoticeAndRefetches')
test('submit_incomplete_highlightsFields')
test('targets_adminAfterLock_asksReason')
test('employee_acknowledgesTargets')
```
- [ ] **Step 2: Run** `npm test`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `npm test`. Expected: PASS.
- [ ] **Step 5: Commit** `git commit -m "feat: review page with targets and rating"`

---

### Task 9: Review page: approvals, challenges, disputes, reopen

**Files:**
- Create: `reviews/ApprovalsSection.tsx`, `reviews/OutcomeSection.tsx`
- Modify: `reviews/ReviewPage.tsx`
- Test: `reviews/ReviewActions.test.tsx`

**Interfaces:**
- Consumes: `POST /approve {rowVersion, comment?}`, `/send-back {rowVersion, comment}`, `/accept`, `/challenge {rowVersion, reason}`, `/dispute/input {comment}`, `/dispute/decide {rowVersion, outcome, comment, items?}`, `/reopen {rowVersion, reason}`.
- Produces:
  - Approval chain list (seq, approver, decision, comment). Approve / Send back (comment required) when the viewer holds the current PENDING step (APPROVER role and lowest pending is theirs).
  - EMPLOYEE in RATED: Accept, Challenge (reason) with the deadline shown.
  - DISPUTED: reason and skip-level input shown; SKIP_LEVEL gets an input box; ADMIN gets Decide (Uphold / Revise; Revise opens the marks form in admin mode) — 403 `CONFLICT_OF_INTEREST` shown as its message.
  - ADMIN on FINAL: Reopen (reason).

- [ ] **Step 1: Write failing tests**
```tsx
test('approver_currentStep_canApprove')
test('approver_notCurrentStep_noButtons')
test('sendBack_requiresComment')
test('approve_doubleClick_oneRequest')
test('employee_rated_acceptOrChallenge')
test('admin_decideRevised_sendsItems')
test('admin_conflict_showsMessage')
test('admin_reopen_needsReason')
```
- [ ] **Step 2: Run** `npm test`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `npm test`. Expected: PASS.
- [ ] **Step 5: Commit** `git commit -m "feat: approve, challenge, dispute and reopen actions"`

---

### Task 10: Lists, disputes queue and reports

**Files:**
- Create: `reviews/MyReviewsPage.tsx`, `reviews/TeamPage.tsx`, `reviews/ApprovalsPage.tsx`, `admin/DisputesPage.tsx`, `admin/ReportPage.tsx`
- Modify: root `README.md` (how to run backend + frontend locally)
- Test: `reviews/Lists.test.tsx`, `admin/Reports.test.tsx`

**Interfaces:**
- Consumes: `GET /api/reviews/mine`, `GET /api/team?cycleId=`, `GET /api/team/export.csv`, `POST /api/cycles/{id}/actuals/import`, `GET /api/approvals`, `GET /api/disputes`, `GET /api/cycles/{id}/report`, `/report.csv`.
- Produces:
  - My reviews: cards per cycle with state and final score when present.
  - My team: cycle picker (default open), table of the subtree with state and score when present, "Export CSV", actuals CSV upload (`CsvUpload`).
  - Approvals: inbox rows linking to the review.
  - Disputes (Admin): queue with reason, skip-level input, "Blocked — no eligible Admin" badge.
  - Report (Admin, from the cycle page): table with a column per field, "Download CSV".
  - README: prerequisites (JDK 21, Docker, Node 20), `docker compose up -d`, `./mvnw quarkus:dev`, `npm run dev`, first platform-owner sign-in from `KPI365_PLATFORM_OWNER_EMAIL` / `KPI365_PLATFORM_OWNER_PASSWORD`.

- [ ] **Step 1: Write failing tests**
```tsx
test('myReviews_hiddenScoreNotShown')
test('team_listsSubtree_andExports')            // download called with /api/team/export.csv
test('approvals_linksToReview')
test('disputes_blockedBadge')
test('report_fieldColumns_andDownload')
```
- [ ] **Step 2: Run** `npm test`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `npm test`, `npm run lint`, `npm run build`. Expected: all pass.
- [ ] **Step 5: Manual smoke:** backend in dev mode + `npm run dev`; sign in as the platform owner, create a company, accept the admin invite (link from the backend log), create a template, add two people, open a cycle, rate, approve, accept. Note anything broken in the ledger and fix it before the commit.
- [ ] **Step 6: Commit** `git commit -m "feat: review lists, disputes queue and reports"`; tick Plan 4 in the roadmap in the same commit.
