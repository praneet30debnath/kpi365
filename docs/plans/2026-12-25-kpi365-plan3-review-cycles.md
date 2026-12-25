# KPI365 Plan 3: Review Cycles and Workflow

**Goal:** A company can run a full review cycle end to end: the Admin opens a cycle, managers set targets and rate their reports, the approval chain signs off, employees accept or challenge, the Admin resolves disputes, and the cycle closes with a report.

**Architecture:** Five new tenant tables (`review_cycle`, `review`, `review_item`, `approval_step`, `dispute`) with the same row-level security as Plans 1–2. The workflow is a pure state machine (`Workflow`) that every transition goes through; services lock the review row, check `rowVersion`, apply the transition, write an audit row and queue an email in one transaction. Who may see or do what is decided in one place (`ReviewAccess`). Scores come from the Plan 2 `ScoreCalculator`; a review points at an immutable published template version, which is its snapshot.

**Tech Stack:** Same as Plans 1–2: Quarkus 4.0.2.1, Java 21, Hibernate ORM Panache, PostgreSQL 16, Jackson 3, Quarkus Scheduler, commons-csv, JUnit 5, RestAssured, Testcontainers 2.

**Spec:** `docs/specs/2026-11-27-kpi365-mvp-design.md` (§6, §6.1–6.3, §8 reports). Roadmap: `docs/plans/2026-11-27-kpi365-roadmap.md`.

## Global Constraints

- Everything from Plans 1–2 still applies: REST under `/api`, UUID keys, `timestamptz`, error JSON `{code, message, details?}`, `company_id` only from the JWT, every tenant query `@Transactional @TenantScoped` plus an explicit `companyId` filter, an audit row for every state change, PATCH bodies as `Map<String,Object>`, writes carry `rowVersion` and lock the row (`PESSIMISTIC_WRITE`) before checking it.
- Review states (spec §6): `DRAFT → IN_APPROVAL → RATED → FINAL`, `RATED → DISPUTED → FINAL`, `IN_APPROVAL → DRAFT` (send back), `FINAL → DRAFT` (reopen), any non-FINAL → `CANCELLED`. Anything else is 409 `INVALID_TRANSITION`.
- Cycle states: `DRAFT → OPEN → CLOSED`. At most one OPEN cycle per company. CLOSED is read-only.
- Company settings: `approvalLevels` 0–3 (default 2), `challengeWindowDays` 1–60 (default 7). Both are copied onto the cycle when it opens; later setting changes do not affect an open cycle.
- Approval chain is built at submit: the rater's manager, then that person's manager, up to `approvalLevels`, skipping deactivated users and the review's employee; sequential; 0 approvers ⇒ straight to RATED.
- Send back needs a comment, returns the review to DRAFT and starts a new approval round. Approvers never edit marks.
- Employee sees marks, scores and comments only in RATED, DISPUTED or FINAL. Targets are visible to the employee at all times.
- Challenge: once per round, reason required, before `challengeDeadline` (= rated time + `challengeWindowDays`). After the deadline, auto-FINAL.
- Conflict of interest (§6.1): nobody acts on, or sees through admin or report features, a review where they are the employee. An admin cannot decide a dispute where they are the rater or an approver in the current round.
- Reopen: admin only, reason required, only from FINAL, only while the cycle is OPEN. Returns to DRAFT, new round, challenge allowed again.
- Targets: editable by the rater while the review is DRAFT and today (UTC) ≤ `targetLockDate`; by an admin any time the cycle is OPEN and the review is DRAFT, with a mandatory `reason` after the lock date.
- Numeric targets and actuals: `numeric` with no precision limit in the DB, at most 4 decimals, 0 ≤ value ≤ 10^12 in the API.
- Final score: 2 decimals (`HALF_UP`) as in Plan 2.
- All timestamps UTC; dates (`startDate`, `endDate`, `targetLockDate`, `ratingDeadline`) are `date` compared to the UTC current date.
- Scheduled jobs are idempotent, `@SystemScoped`, and disabled in tests (`%test.quarkus.scheduler.enabled=false`); tests call the job methods directly.

## Review Focus

1. **Two approvers or an approver and the rater acting on the same review at once** (double-click approve, send back while rater re-submits): exactly one wins; the other gets 409 `STALE_VERSION` or `INVALID_TRANSITION`, never a double step or a 500. Test: Task 8 `approveTwice_secondIs409`.
2. **Employee peeking at a rating before RATED** through any read path (single review, my reviews, team list of a manager who is also an employee, report CSV): marks and score are absent. Tests: Task 5 `employee_beforeRated_seesNoMarks`, Task 12 `managerExport_hidesUnratedScores`.
3. **Admin acting on their own review** (deciding their own dispute, reopening, seeing it in the admin list or report): refused or excluded. Tests: Task 9 `adminDecidingOwnDispute_403`, Task 5 `adminList_excludesOwnReview`, Task 12 `report_excludesViewer`.
4. **Approver deactivated while their step is pending:** the step moves to the next person up, or is skipped; the review never gets stuck. Test: Task 11 `approverDeactivated_stepMovesUp`.
5. **Auto-finalize job running twice or after a long sleep:** every overdue RATED review becomes FINAL exactly once (one audit row), nothing else changes. Test: Task 10 `autoFinalize_isIdempotent`.

---

## File Structure

```
backend/src/main/resources/db/migration/V4__review_cycles.sql
backend/src/main/java/com/kpi365/
  company/CompanySettingsResource.java   GET/PATCH /api/company/settings
  company/CompanySettingsService.java
  review/CycleStatus.java, ReviewState.java, Decision.java, DisputeOutcome.java
  review/Workflow.java                   pure: allowed transitions
  review/ReviewCycle.java, Review.java, ReviewItem.java, ApprovalStep.java, Dispute.java   entities
  review/ReviewDtos.java                 request/response records
  review/CycleService.java, CycleResource.java       /api/cycles
  review/ReviewAccess.java               who is the viewer to this review (EMPLOYEE, RATER, APPROVER, ...)
  review/ReviewReader.java               views with redaction; mine, team, admin lists; subtree query
  review/ReviewResource.java             /api/reviews/** reads and actions
  review/TargetService.java              targets, acknowledge, target CSV import
  review/MarkService.java                marks, actuals CSV import, item scoring
  review/ApprovalService.java            submit, chain, approve, send back, inbox
  review/OutcomeService.java             accept, challenge, dispute input/decide, reopen
  review/ReviewJobs.java                 auto-finalize, reminders
  review/ReviewLifecycle.java            reactions to user deactivation
  review/ReviewNotifier.java             emails to the next actor (via EmailOutbox)
  review/ReportService.java, ReportResource.java     reports and CSV exports
backend/src/test/java/com/kpi365/review/
  ReviewRowLevelSecurityTest.java, WorkflowTest.java (plain JUnit), CompanySettingsTest.java,
  CycleTest.java, CycleFixupTest.java, ReviewVisibilityTest.java, TargetTest.java, MarkTest.java,
  ApprovalTest.java, OutcomeTest.java, ReviewJobsTest.java, ReviewLifecycleTest.java, ReportTest.java
backend/src/test/java/com/kpi365/support/ReviewFixture.java   builds a company, hierarchy, template and open cycle
```

---

### Task 1: Schema and isolation for reviews

**Files:**
- Create: `V4__review_cycles.sql`, `review/CycleStatus.java`, `ReviewState.java`, `Decision.java`, `DisputeOutcome.java`
- Modify: `support/TestData.java` (truncate the new tables)
- Test: `review/ReviewRowLevelSecurityTest.java`

**Interfaces:**
- Produces tables (all with `company_id uuid not null references company(id)`, RLS `ENABLE` + `FORCE` + `tenant_isolation`):
  - `review_cycle(id, company_id, name text not null, start_date date not null, end_date date not null, target_lock_date date not null, rating_deadline date not null, status text not null default 'DRAFT' check in (DRAFT,OPEN,CLOSED), approval_levels int null, challenge_window_days int null, opened_at, closed_at timestamptz null, created_at, row_version int not null default 0)`; check `start_date <= end_date`; partial unique `review_cycle_one_open_uq (company_id) where status='OPEN'`.
  - `review(id, company_id, cycle_id fk, employee_id fk app_user, rater_id fk null, template_id fk kpi_template null, state text not null default 'DRAFT' check in the six states, round int not null default 1, targets_acknowledged_at, rated_at, challenge_deadline, finalized_at timestamptz null, challenge_used boolean not null default false, final_score numeric(4,2) null, last_reminder_on date null, row_version int not null default 0)`; unique `review_cycle_employee_uq (cycle_id, employee_id)`.
  - `review_item(id, company_id, review_id fk on delete cascade, field_id fk kpi_field, target numeric null, actual numeric null, rating int null check 1–5, yes_no boolean null, score int null check 1–5, comment text null)`; unique `(review_id, field_id)`.
  - `approval_step(id, company_id, review_id fk on delete cascade, round int, seq int, approver_id fk, decision text not null default 'PENDING' check in (PENDING,APPROVED,SENT_BACK,SKIPPED), comment text null, decided_at timestamptz null)`; unique `(review_id, round, seq)`.
  - `dispute(id, company_id, review_id fk, round int, reason text not null, skip_level_id uuid null, skip_level_comment text null, decided_by uuid null, outcome text null check in (UPHELD,REVISED), resolution_comment text null, created_at, decided_at)`; unique `(review_id, round)`.
  - Plan 2 carry-over (M3): `unique (id, company_id)` on `kpi_template` and `review_cycle`, `review`; child FKs `review(template_id, company_id)`, `review_item(review_id, company_id)`, `review(cycle_id, company_id)` are composite so a row can never point into another company; CHECKs on `kpi_field.type`, `unit`, `direction` and `kpi_template.status` value lists.
- Enums: `CycleStatus{DRAFT, OPEN, CLOSED}`, `ReviewState{DRAFT, IN_APPROVAL, RATED, DISPUTED, FINAL, CANCELLED}`, `Decision{PENDING, APPROVED, SENT_BACK, SKIPPED}`, `DisputeOutcome{UPHELD, REVISED}`.

- [ ] **Step 1: Write failing test `ReviewRowLevelSecurityTest`** (style of `KpiRowLevelSecurityTest`)
```java
@Test void tenantA_seesOnlyOwnCyclesAndReviews()
@Test void tenantA_seesOnlyOwnItemsStepsAndDisputes()
@Test void insertReviewForOtherTenant_rejected()          // "row-level security"
@Test void reviewPointingAtOtherCompanysTemplate_rejected() // composite FK violation
@Test void twoOpenCyclesInOneCompany_rejected()           // review_cycle_one_open_uq
@Test void twoReviewsForSameEmployeeInCycle_rejected()
```
- [ ] **Step 2: Run** `./mvnw test -Dtest=ReviewRowLevelSecurityTest`. Expected: FAIL (relation "review_cycle" does not exist).
- [ ] **Step 3: Write `V4__review_cycles.sql`** and the four enums; add the five tables to `TestData.deleteAll()`.
- [ ] **Step 4: Run** `./mvnw test`. Expected: all pass (176 + 6).
- [ ] **Step 5: Commit** `git commit -m "feat: review cycle, review, item, approval and dispute tables with row-level security"`

---

### Task 2: Workflow state machine

**Files:**
- Create: `review/Workflow.java`
- Modify: `kpi/scoring/ScoreCalculator.java` (add `finalScore(List<WeightedScore>)`; Plan 2 M4)
- Test: `review/WorkflowTest.java`, `kpi/scoring/ScoreCalculatorTest.java`

**Interfaces:**
- Produces:
  - `enum Workflow.Action { SUBMIT, APPROVE_LAST, SEND_BACK, ACCEPT, CHALLENGE, EXPIRE, DECIDE, REOPEN, CANCEL }`
  - `static ReviewState Workflow.next(ReviewState from, Action a)` → target state, or throws `ApiException` 409 `INVALID_TRANSITION`. Table: DRAFT+SUBMIT→IN_APPROVAL; IN_APPROVAL+APPROVE_LAST→RATED; IN_APPROVAL+SEND_BACK→DRAFT; RATED+ACCEPT→FINAL; RATED+EXPIRE→FINAL; RATED+CHALLENGE→DISPUTED; DISPUTED+DECIDE→FINAL; FINAL+REOPEN→DRAFT; {DRAFT,IN_APPROVAL,RATED,DISPUTED}+CANCEL→CANCELLED. SUBMIT with zero approvers is done as SUBMIT then APPROVE_LAST by the caller.
  - `record ScoreCalculator.WeightedScore(int weight, int score)`; `static BigDecimal finalScore(List<WeightedScore>)`; the `Map` overload delegates to it.

- [ ] **Step 1: Write failing tests**
```java
@ParameterizedTest @MethodSource("allowed") void allowedTransitions(ReviewState from, Action a, ReviewState to)
@Test void everyOtherPair_isInvalidTransition()   // loops all 6×9 pairs not in the table → 409 INVALID_TRANSITION
@Test void finalAndCancelled_cannotBeCancelled()
// ScoreCalculatorTest
@Test void finalScore_fromWeightedPairs()          // (50,5),(30,3),(20,1) → 3.60
```
- [ ] **Step 2: Run** `./mvnw test -Dtest=WorkflowTest+ScoreCalculatorTest`. Expected: FAIL (classes missing).
- [ ] **Step 3: Implement** with an `EnumMap<ReviewState, Map<Action, ReviewState>>`.
- [ ] **Step 4: Run** the same. Expected: PASS.
- [ ] **Step 5: Commit** `git commit -m "feat: review workflow state machine"`

---

### Task 3: Company settings and the hierarchy lock

**Files:**
- Create: `company/CompanySettingsService.java`, `company/CompanySettingsResource.java`
- Modify: `users/HierarchyValidator.java` (Plan 1 I-5)
- Test: `company/CompanySettingsTest.java`, `users/HierarchyRaceTest.java`

**Interfaces:**
- Produces: `GET /api/company/settings` → `{approvalLevels, challengeWindowDays}` (admin). `PATCH /api/company/settings` `{approvalLevels?, challengeWindowDays?}` → 200 view; out of range → 400 `VALIDATION_FAILED`; audit `COMPANY_SETTINGS_UPDATED`.
- `HierarchyValidator.assertValidManager` first runs `select pg_advisory_xact_lock(hashtext('hierarchy:' || :companyId))`, so two concurrent manager changes in one company run one after the other and the loop check sees the other's write.

- [ ] **Step 1: Write failing tests**
```java
@Test void get_returnsDefaults()                    // 2, 7
@Test void patch_updatesAndAudits()                 // approvalLevels 0 → 200; audit row exists
@Test void patch_outOfRange_400()                   // approvalLevels 4, challengeWindowDays 0 and 61
@Test void nonAdmin_403()
// HierarchyRaceTest: A and B have no managers; two parallel PATCHes set A.manager=B and B.manager=A
@Test void concurrentManagerSwap_onlyOneSucceeds()   // statuses {200, 400 MANAGER_LOOP} in some order
```
- [ ] **Step 2: Run** `./mvnw test -Dtest=CompanySettingsTest+HierarchyRaceTest`. Expected: FAIL (404s; the race test gets two 200s).
- [ ] **Step 3: Implement.** Use the error code the existing loop check already throws; if it differs from `MANAGER_LOOP`, use that and say so in the ledger.
- [ ] **Step 4: Run** `./mvnw test`. Expected: all pass.
- [ ] **Step 5: Commit** `git commit -m "feat: company settings API; serialize manager changes per company"`

---

### Task 4: Cycles (create, edit, open, close, overview)

**Files:**
- Create: `review/ReviewCycle.java`, `Review.java`, `ReviewItem.java`, `ReviewDtos.java`, `CycleService.java`, `CycleResource.java`
- Create: `support/ReviewFixture.java`
- Modify: `common/ApiExceptionMapper.java` (`review_cycle_one_open_uq` → 409 `CYCLE_ALREADY_OPEN`, `review_cycle_employee_uq` → 409 `REVIEW_EXISTS`)
- Test: `review/CycleTest.java`

**Interfaces:**
- Consumes: `TemplateResolver.publishedByKey()` + `pick(...)`, `KpiField`, `Company`.
- Produces (all `@RolesAllowed("admin")`):
  - `POST /api/cycles` `{name, startDate, endDate, targetLockDate, ratingDeadline}` → 201 `CycleView{id, name, startDate, endDate, targetLockDate, ratingDeadline, status, approvalLevels, challengeWindowDays, rowVersion}`. Name 1–120; `startDate ≤ endDate`, `targetLockDate` and `ratingDeadline` within [startDate, endDate] else 400 `INVALID_DATES`.
  - `GET /api/cycles` (newest first), `GET /api/cycles/{id}`, `PATCH /api/cycles/{id}` (DRAFT only, else 409 `CYCLE_NOT_DRAFT`), `DELETE /api/cycles/{id}` (DRAFT only).
  - `POST /api/cycles/{id}/open` `{rowVersion}`: copies settings, creates one `review` per INVITED or ACTIVE user with rater = their manager if that manager is not DEACTIVATED (else null), template = matching published template (else null), and one `review_item` per field of that template. Audit `CYCLE_OPENED`.
  - `POST /api/cycles/{id}/close` `{rowVersion}`: 409 `REVIEWS_NOT_FINAL` with `details [{reviewId}]` unless every non-CANCELLED review is FINAL.
  - `GET /api/cycles/{id}/overview` → `{counts: {DRAFT: n, ...}, needsRater: n, needsTemplate: n, overdue: n}`; overdue = DRAFT reviews when today > ratingDeadline.
  - Entities map Task 1 columns; `Review` and `ReviewCycle` have `@Version rowVersion`.
  - `ReviewFixture.build()` → record with ids for company, admin `hr` (no manager), hierarchy `ceo` → `boss` → `mgr` → `emp1`, `emp2`, a published template (RATING 60 + NUMERIC INR 40) for role "Sales", and `openCycle()` → cycle id. Each test gets a bearer per user.

- [ ] **Step 1: Write failing tests `CycleTest`**
```java
@Test void create_draftCycle_201()
@Test void create_badDates_400()                    // lock date after end date → INVALID_DATES
@Test void patch_openCycle_409()
@Test void open_createsReviewPerEmployee()          // INVITED + ACTIVE users, not DEACTIVATED; items per template field
@Test void open_noManager_raterNull()               // hr has no manager → rater null; counted in overview.needsRater
@Test void open_noTemplate_templateNull()           // user with role "Ops" → needsTemplate 1
@Test void open_snapshotsSettings()                 // change settings after open → cycle keeps old values
@Test void openSecondCycle_409()                    // CYCLE_ALREADY_OPEN
@Test void close_withNonFinalReviews_409()          // REVIEWS_NOT_FINAL, details list review ids
@Test void close_allFinalOrCancelled_200()          // states set via SQL
@Test void nonAdmin_403()
```
- [ ] **Step 2: Run** `./mvnw test -Dtest=CycleTest`. Expected: FAIL (404).
- [ ] **Step 3: Implement.** Opening locks the cycle row; bulk-insert reviews and items in the same transaction.
- [ ] **Step 4: Run** `./mvnw test`. Expected: all pass.
- [ ] **Step 5: Commit** `git commit -m "feat: review cycles with open, close and overview"`

---

### Task 5: Reading reviews (visibility)

**Files:**
- Create: `review/ReviewAccess.java`, `review/ReviewReader.java`, `review/ReviewResource.java` (read endpoints)
- Test: `review/ReviewVisibilityTest.java`

**Interfaces:**
- Produces:
  - `enum ReviewAccess.Role { EMPLOYEE, RATER, APPROVER, SKIP_LEVEL, ANCESTOR, ADMIN, NONE }`; `Set<Role> rolesOf(Review r, UUID viewer, boolean viewerIsAdmin)`. APPROVER = any step of the current round; SKIP_LEVEL = `dispute.skip_level_id` of the current round; ANCESTOR = viewer is above the employee in the current hierarchy (recursive CTE over `manager_id`); ADMIN is dropped when the viewer is the employee.
  - `boolean marksVisible(Set<Role>, ReviewState)`: true for RATER, APPROVER, SKIP_LEVEL, ADMIN; for EMPLOYEE and ANCESTOR only in RATED, DISPUTED, FINAL.
  - `ReviewView{id, cycleId, cycleName, employee{id,name}, rater{id,name}?, templateId?, state, round, rowVersion, targetsAcknowledgedAt, challengeDeadline, challengeUsed, finalScore?, items[{fieldId, name, type, unit, unitLabel, weight, direction, target, actual?, rating?, yes?, score?, comment?}], approvals[{seq, approver{id,name}, decision, comment, decidedAt}]?, dispute?, viewerRoles[]}`. Hidden fields are null (omitted). Approvals and dispute hidden from the employee before RATED.
  - `GET /api/reviews/{id}` → 404 `REVIEW_NOT_FOUND` when roles = {NONE} (never 403, so ids don't leak).
  - `GET /api/reviews/mine` → my reviews across cycles, newest cycle first, redacted.
  - `GET /api/team?cycleId=` → reviews of my whole subtree in that cycle (default: the OPEN cycle), each redacted for me.
  - `GET /api/cycles/{id}/reviews?state=&needsRater=&needsTemplate=` (admin) → all reviews except the viewer's own.

- [ ] **Step 1: Write failing tests**
```java
@Test void employee_beforeRated_seesNoMarks()       // marks set via SQL, state DRAFT and IN_APPROVAL → actual/rating/score/finalScore absent, targets present
@Test void employee_afterRated_seesMarks()
@Test void rater_seesMarksInDraft()
@Test void ancestor_seesStatusButNoMarksBeforeRated() // boss on emp1 in DRAFT
@Test void unrelatedEmployee_404()                   // emp2 reading emp1's review
@Test void adminList_excludesOwnReview()
@Test void admin_readingOwnReview_getsEmployeeView()
@Test void team_listsWholeSubtree()                  // boss sees mgr, emp1, emp2
@Test void otherCompany_404()
```
- [ ] **Step 2: Run** `./mvnw test -Dtest=ReviewVisibilityTest`. Expected: FAIL (404 on every endpoint).
- [ ] **Step 3: Implement.** Every endpoint builds views through `ReviewReader`, which always applies `marksVisible`; there is no unredacted public path.
- [ ] **Step 4: Run** `./mvnw test`. Expected: all pass.
- [ ] **Step 5: Commit** `git commit -m "feat: review read endpoints with role-based visibility"`

---

### Task 6: Cycle fix-ups (rater, template, joiner, exclude)

**Files:**
- Modify: `review/CycleService.java`, `review/ReviewResource.java`
- Test: `review/CycleFixupTest.java`

**Interfaces:**
- Produces (admin, cycle OPEN, review DRAFT, never the admin's own review → 403 `OWN_REVIEW`):
  - `PUT /api/reviews/{id}/rater` `{rowVersion, raterId}`: rater must be ACTIVE or INVITED, same company, not the employee (400 `INVALID_RATER`). Audit `RATER_ASSIGNED`.
  - `PUT /api/reviews/{id}/template` `{rowVersion, templateId}`: published template only (400 `TEMPLATE_NOT_PUBLISHED`); 409 `MARKS_ENTERED` if any item has an actual, rating or yes/no; replaces items (targets are dropped). Audit `TEMPLATE_ASSIGNED`.
  - `POST /api/cycles/{id}/reviews` `{employeeId}` → 201 review for a joiner, built like at open; 409 `REVIEW_EXISTS` if present.
  - `POST /api/reviews/{id}/exclude` `{rowVersion, reason}` → CANCELLED via `Workflow` (reason required). Audit `REVIEW_EXCLUDED`.

- [ ] **Step 1: Write failing tests**
```java
@Test void assignRater_200()
@Test void assignRater_employeeThemself_400()
@Test void assignTemplate_rebuildsItems()
@Test void assignTemplate_afterMarks_409()
@Test void addJoiner_201_thenDuplicate_409()
@Test void exclude_cancelsReview()
@Test void fixup_onClosedCycle_409()                 // CYCLE_NOT_OPEN
@Test void fixup_ownReview_403()
@Test void staleRowVersion_409()
```
- [ ] **Step 2: Run** `./mvnw test -Dtest=CycleFixupTest`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `./mvnw test`. Expected: all pass.
- [ ] **Step 5: Commit** `git commit -m "feat: assign raters and templates, add joiners, exclude employees"`

---

### Task 7: Targets and acknowledgement

**Files:**
- Create: `review/TargetService.java`
- Modify: `review/ReviewResource.java`, `review/CycleResource.java`
- Test: `review/TargetTest.java`

**Interfaces:**
- Produces:
  - `PUT /api/reviews/{id}/targets` `{rowVersion, targets: [{fieldId, target}], reason?}`: NUMERIC fields only (400 `NOT_NUMERIC_FIELD`); value rules from Global Constraints (400 `INVALID_NUMBER`); rater before or on the lock date, else 409 `TARGETS_LOCKED`; admin (not own review) any time while OPEN, `reason` required after the lock date (400 `REASON_REQUIRED`); review must be DRAFT (409 `INVALID_TRANSITION`). Audit `TARGETS_SET` with before/after; email the employee.
  - `POST /api/reviews/{id}/acknowledge-targets` (employee only): sets `targetsAcknowledgedAt` once; repeat is a no-op 200. Never required for any later step.
  - `POST /api/cycles/{id}/targets/import` (admin, `text/csv` and the content types `/api/users/import` accepts): columns `employee_email, field, target`. Validates every row first (unknown employee, unknown field name on that employee's template, non-numeric field, bad number, review not DRAFT); any error → 400 `IMPORT_INVALID` with `details [{row, message}]` and nothing written; else 200 `{updated: n}`.

- [ ] **Step 1: Write failing tests**
```java
@Test void rater_setsTargets_beforeLock()
@Test void rater_afterLock_409()                     // targetLockDate set to yesterday via SQL
@Test void admin_afterLock_needsReason()             // without reason → 400; with → 200 + audit has reason
@Test void ratingField_target_400()
@Test void negativeTarget_400()
@Test void employee_seesTargets_andAcknowledges()
@Test void acknowledgeTwice_keepsFirstTime()
@Test void import_allValid_updates()
@Test void import_oneBadRow_writesNothing()          // details row 3
@Test void nonRater_403()                            // emp2 setting emp1's targets
```
- [ ] **Step 2: Run** `./mvnw test -Dtest=TargetTest`. Expected: FAIL.
- [ ] **Step 3: Implement.** Reuse `UserCsvImporter`'s CSV parsing setup (BOM, trimmed headers).
- [ ] **Step 4: Run** `./mvnw test`. Expected: all pass.
- [ ] **Step 5: Commit** `git commit -m "feat: per-employee targets with lock date, acknowledgement and CSV import"`

---

### Task 8: Marks, submit and approvals

**Files:**
- Create: `review/ApprovalStep.java`, `review/MarkService.java`, `review/ApprovalService.java`, `review/ReviewNotifier.java`
- Modify: `review/ReviewResource.java`, `review/CycleResource.java`
- Test: `review/MarkTest.java`, `review/ApprovalTest.java`

**Interfaces:**
- Consumes: `ScoreCalculator.fieldScore`, `finalScore(List<WeightedScore>)`, `KpiField.toDef()`, `Workflow.next`, `EmailOutbox.enqueue`.
- Produces:
  - `PUT /api/reviews/{id}/marks` `{rowVersion, items: [{fieldId, rating?, yes?, actual?, comment?}]}` (rater only, DRAFT, cycle OPEN): saves partial marks; recomputes `score` for each complete item and leaves the rest null; a mark that can't be scored → 400 from `ScoringException` with `details [{fieldId}]`. Client-sent scores are ignored.
  - `POST /api/cycles/{id}/actuals/import` (any user; rows only for reviews where the uploader is rater): columns `employee_email, field, value` (`value` = number for NUMERIC, 1–5 for RATING, yes/no for YES_NO); same validate-all-then-write rule as targets.
  - `POST /api/reviews/{id}/submit` `{rowVersion}` (rater): every item scored, else 400 `MARKS_INCOMPLETE` with `details [{fieldId}]`; sets `finalScore`; builds the chain for the current round from the cycle's `approvalLevels`; zero approvers ⇒ RATED immediately (`ratedAt`, `challengeDeadline`). Email the first approver or the employee.
  - `GET /api/approvals` → reviews where I hold the lowest PENDING step of the current round (full view).
  - `POST /api/reviews/{id}/approve` `{rowVersion, comment?}` (current approver only, else 403 `NOT_YOUR_STEP`): last step ⇒ RATED.
  - `POST /api/reviews/{id}/send-back` `{rowVersion, comment}` (current approver; comment required → 400 `COMMENT_REQUIRED`): step SENT_BACK, review DRAFT, `round + 1`; email the rater.
  - `ReviewNotifier`: `submitted(review, approver)`, `rated(review)`, `sentBack(review)`, plus the methods Tasks 7, 9 and 11 add; plain-text bodies linking to `${kpi365.app-base-url}/reviews/{id}`.

- [ ] **Step 1: Write failing tests**
```java
// MarkTest
@Test void saveMarks_scoresCompleteItemsOnly()
@Test void saveMarks_notRater_403()
@Test void saveMarks_clientScoreIgnored()
@Test void saveMarks_numericWithoutTarget_400()     // INPUT_MISSING with fieldId
@Test void actualsImport_onlyOwnReports()            // row for someone else's report → IMPORT_INVALID
// ApprovalTest (approvalLevels 2: mgr rates emp1; chain is boss, then ceo)
@Test void submit_incomplete_400()
@Test void submit_buildsTwoStepChain()               // boss seq 1, ceo seq 2; state IN_APPROVAL; email to boss
@Test void approvalsInbox_showsOnlyCurrentStep()     // ceo's inbox empty until boss approves
@Test void approveAll_rated_withDeadline()           // challengeDeadline = ratedAt + 7 days
@Test void notYourStep_403()                         // ceo approving before boss
@Test void sendBack_requiresComment_andResets()      // DRAFT, round 2, rater emailed; resubmit builds fresh steps for round 2
@Test void zeroLevels_straightToRated()
@Test void topOfOrg_missingLevelsSkipped()           // rater with one manager above → one step
@Test void approverCannotEditMarks_403()
@Test void approveTwice_secondIs409()               // two parallel approves by boss → one 200, one 409
```
- [ ] **Step 2: Run** `./mvnw test -Dtest=MarkTest+ApprovalTest`. Expected: FAIL.
- [ ] **Step 3: Implement.** Every action: lock review row, check `rowVersion` (409 `STALE_VERSION`), `Workflow.next`, audit, notify. Chain building walks `manager_id` from the rater upward with the hierarchy as it is now (spec §6.3).
- [ ] **Step 4: Run** `./mvnw test`. Expected: all pass.
- [ ] **Step 5: Commit** `git commit -m "feat: rating, submit and sequential approval chain"`

---

### Task 9: Accept, challenge, disputes and reopen

**Files:**
- Create: `review/Dispute.java`, `review/OutcomeService.java`
- Modify: `review/ReviewResource.java`, `review/ReviewNotifier.java`
- Test: `review/OutcomeTest.java`

**Interfaces:**
- Produces:
  - `POST /api/reviews/{id}/accept` `{rowVersion}` (employee, RATED) → FINAL, `finalizedAt`.
  - `POST /api/reviews/{id}/challenge` `{rowVersion, reason}` (employee, RATED, before `challengeDeadline` else 409 `CHALLENGE_WINDOW_CLOSED`, `challengeUsed` false else 409 `ALREADY_CHALLENGED`, reason 1–2000 chars) → DISPUTED; dispute row with `skipLevelId` = rater's current manager (may be null). Email the skip-level and every eligible admin.
  - `GET /api/disputes` (admin) → open disputes except the viewer's own review, each with `blocked: true` when no eligible admin exists. Eligible admin = ACTIVE admin who is not the employee, the rater, or an approver in the current round.
  - `POST /api/reviews/{id}/dispute/input` `{comment}` (skip-level only, while DISPUTED; may overwrite).
  - `POST /api/reviews/{id}/dispute/decide` `{rowVersion, outcome, comment, items?}` (eligible admin, else 403 `CONFLICT_OF_INTEREST`; own review → 403 `OWN_REVIEW`): UPHELD keeps marks; REVISED applies `items` like `PUT marks` (by the admin) and recomputes scores; → FINAL. Email employee and rater.
  - `POST /api/reviews/{id}/reopen` `{rowVersion, reason}` (admin, not own, cycle OPEN else 409 `CYCLE_NOT_OPEN`) → DRAFT, `round + 1`, `challengeUsed=false`, clears `ratedAt`, `challengeDeadline`, `finalizedAt`, `finalScore`; marks kept for the rater to edit. Email the rater. While reopened the employee's view shows no marks (Task 5 rule already does this).

- [ ] **Step 1: Write failing tests**
```java
@Test void accept_final()
@Test void challenge_disputed_skipLevelAndAdminsEmailed()
@Test void challenge_afterDeadline_409()
@Test void challengeTwiceInRound_409()               // decided → reopen → rated again → challenge allowed
@Test void skipLevelInput_saved()
@Test void decideUpheld_final_scoreUnchanged()
@Test void decideRevised_recomputesScore()
@Test void adminWhoIsApprover_cannotDecide_403()
@Test void adminDecidingOwnDispute_403()
@Test void noEligibleAdmin_disputeListedAsBlocked()
@Test void reopen_backToDraft_employeeSeesNoMarks()
@Test void reopen_closedCycle_409()
@Test void reopen_reasonRequired_400()
```
- [ ] **Step 2: Run** `./mvnw test -Dtest=OutcomeTest`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `./mvnw test`. Expected: all pass.
- [ ] **Step 5: Commit** `git commit -m "feat: accept, challenge, dispute resolution and reopen"`

---

### Task 10: Reminders and auto-finalize jobs

**Files:**
- Create: `review/ReviewJobs.java`
- Modify: `review/ReviewNotifier.java`
- Test: `review/ReviewJobsTest.java`

**Interfaces:**
- Produces:
  - `@Scheduled(every = "10m", concurrentExecution = SKIP) int autoFinalize()`: RATED reviews with `challengeDeadline <= now()` → FINAL via `Workflow` (`EXPIRE`), audit actor `SYSTEM`, email employee. Each review in its own transaction with a row lock and a state re-check, so a concurrent accept or challenge wins cleanly.
  - `@Scheduled(every = "1h", concurrentExecution = SKIP) int sendReminders()`: for OPEN cycles, DRAFT reviews with a rater when today ≥ `ratingDeadline − 2 days`, at most once per UTC day per review (`last_reminder_on`); email the rater ("due on …" or "overdue since …").
  - Both return how many reviews they touched.

- [ ] **Step 1: Write failing tests**
```java
@Test void autoFinalize_finalizesOnlyExpired()       // one expired, one not
@Test void autoFinalize_isIdempotent()               // second run returns 0; one audit row
@Test void reminders_onlyNearOrPastDeadline()
@Test void reminders_oncePerDay()
```
- [ ] **Step 2: Run** `./mvnw test -Dtest=ReviewJobsTest`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `./mvnw test`. Expected: all pass.
- [ ] **Step 5: Commit** `git commit -m "feat: auto-finalize expired ratings and send deadline reminders"`

---

### Task 11: Deactivation effects

**Files:**
- Create: `review/ReviewLifecycle.java`
- Modify: `users/UserService.java` (`deactivate` calls `ReviewLifecycle.onDeactivated(userId)` in the same transaction)
- Test: `review/ReviewLifecycleTest.java`

**Interfaces:**
- Produces: `void onDeactivated(UUID userId)`:
  - the user's own non-FINAL, non-CANCELLED reviews in OPEN cycles → CANCELLED (audit `REVIEW_CANCELLED`);
  - every PENDING step they hold in the current round moves to the next ACTIVE manager above them who is not the employee and not already in the chain; if none, the step becomes SKIPPED, and if it was the last step the review becomes RATED (email employee).
  - DRAFT reviews they rate keep them as rater and show up in `needsRater` (overview counts reviews whose rater is DEACTIVATED).

- [ ] **Step 1: Write failing tests**
```java
@Test void employeeDeactivated_reviewCancelled()
@Test void approverDeactivated_stepMovesUp()
@Test void lastApproverDeactivated_noOneAbove_reviewRated()
@Test void raterDeactivated_countsAsNeedsRater()
```
- [ ] **Step 2: Run** `./mvnw test -Dtest=ReviewLifecycleTest`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `./mvnw test`. Expected: all pass.
- [ ] **Step 5: Commit** `git commit -m "feat: cancel reviews and move approval steps when users are deactivated"`

---

### Task 12: Reports and CSV exports

**Files:**
- Create: `review/ReportService.java`, `review/ReportResource.java`
- Test: `review/ReportTest.java`

**Interfaces:**
- Produces:
  - `GET /api/cycles/{id}/report` (admin) → rows `{employee{id,name,email}, roleTitle, department, rater{name}?, state, finalScore?, items[{field, score}]}` for every review except the viewer's own, sorted by employee name.
  - `GET /api/cycles/{id}/report.csv` (admin): `text/csv`, columns `employee_name, employee_email, role_title, department, rater, state, final_score`, then one column per field name seen in the cycle (score), blank when not visible or not scored.
  - `GET /api/team/export.csv?cycleId=` (any manager): same columns for the caller's subtree, with scores blank unless `ReviewAccess.marksVisible` is true for the caller.
  - Values starting with `=`, `+`, `-` or `@` are prefixed with `'` (CSV injection).

- [ ] **Step 1: Write failing tests**
```java
@Test void report_listsAllButViewer()
@Test void report_excludesViewer()
@Test void reportCsv_hasFieldColumns()
@Test void managerExport_hidesUnratedScores()
@Test void csv_escapesFormulaCells()                 // employee named "=cmd" → "'=cmd"
@Test void nonAdminReport_403()
```
- [ ] **Step 2: Run** `./mvnw test -Dtest=ReportTest`. Expected: FAIL.
- [ ] **Step 3: Implement** with commons-csv `CSVPrinter`.
- [ ] **Step 4: Run** `./mvnw verify`. Expected: BUILD SUCCESS, all tests pass.
- [ ] **Step 5: Commit** `git commit -m "feat: cycle reports and CSV exports"`; tick Plan 3 in the roadmap in the same commit.
