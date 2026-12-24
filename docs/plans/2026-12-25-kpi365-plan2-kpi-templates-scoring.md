# KPI365 Plan 2: KPI Templates and Scoring

**Goal:** Company Admins can build versioned KPI templates (rating, yes/no and numeric fields with units, weights, direction and score bands) and assign them by role and department, and the system turns marks into a 1–5 field score and a weighted final score.

**Architecture:** Two new tenant tables (`kpi_template`, `kpi_field`) with the same row-level-security pattern as Plan 1, behind admin-only endpoints. Scoring is a pure Java engine with no database access, so Plan 3 (review cycles) can call it directly. Published templates are immutable; editing one creates a new draft version in the same family.

**Tech Stack:** Same as Plan 1: Quarkus 4.0.2.1, Java 21, Hibernate ORM Panache, PostgreSQL 16, Jackson 3, JUnit 5, RestAssured, Testcontainers 2.

**Spec:** `docs/specs/2026-11-27-kpi365-mvp-design.md` (§5 entities, §5.1 scoring, §5.2 template assignment). Roadmap: `docs/plans/2026-11-27-kpi365-roadmap.md`.

## Global Constraints

- Everything from Plan 1 still applies: REST under `/api`, UUID keys, `timestamptz`, error JSON `{code, message, details?}`, `company_id` only from the JWT, every tenant query `@Transactional @TenantScoped` plus an explicit `companyId` filter, and an audit row for every state change.
- New tenant tables get the three RLS statements from `V2__row_level_security.sql` (`ENABLE`, `FORCE`, `CREATE POLICY tenant_isolation ... app_tenant_ok(company_id)`).
- All template endpoints are `@RolesAllowed("admin")`.
- Weights are whole percentages, 1–100 per field; a template can only be published when they sum to exactly 100.
- Field types: `RATING_1_5`, `YES_NO`, `NUMERIC`. Units (numeric only): `INR`, `PERCENT`, `COUNT`, `HOURS`, `CUSTOM` (+ `unitLabel`, required for CUSTOM). Direction (numeric only): `HIGHER_BETTER` (default), `LOWER_BETTER`.
- Bands (numeric only) are four achievement thresholds in percent for scores 5, 4, 3, 2; below the last is 1. Default: `100, 90, 75, 50`. They must be strictly decreasing and each 0–1000.
- Scoring (spec §5.1, verbatim): RATING → the rating; YES_NO → yes 5, no 1; NUMERIC achievement = actual ÷ target (HIGHER_BETTER) or target ÷ actual (LOWER_BETTER; actual 0 ⇒ maximum achievement). Final score = Σ(field score × weight) ÷ 100.
- Final score is returned with 2 decimals (`HALF_UP`); the UI shows 1.
- Template statuses: `DRAFT` → `PUBLISHED` → `ARCHIVED`. Only drafts can be edited or deleted.
- Matching (spec §5.2): role + department > role only > department only > company default (both empty). Role and department compare case-insensitively after trimming.
- Limits: template name 1–120 chars, field name 1–120 chars, at most 30 fields per template.
- Plan 1 left `I-5` (concurrent manager-loop race) to Plan 3, not this plan.

## Review Focus

1. **Lower-is-better field where the actual is 0** (e.g. zero customer complaints): gets 5, never a division by zero. Test: Task 2 `numeric_lowerBetter_actualZero_isFive`.
2. **Target of 0 or a negative target/actual on a numeric field:** a clear 400 explaining the target must be above 0, never a 500 from `ArithmeticException`. Tests: Task 2 `numeric_zeroTarget_rejected`, Task 7 `preview_zeroTarget_400`.
3. **Achievement landing exactly on a band edge** (90.00% of target) or just under it (89.99%): exactly 90% earns the higher score and 89.99% doesn't. Test: Task 2 `numeric_exactlyOnThreshold_getsHigherScore`.
4. **Role or department typed with different case or spaces** ("Sales Executive " vs "sales executive"): still matches, and two templates for the same pair are treated as a clash at publish. Tests: Task 5 `publish_sameKeyDifferentCase_409`, Task 6 `resolve_caseAndSpaceInsensitive`.
5. **Two admins: one edits a draft while the other publishes it:** the edit is refused (409 `NOT_DRAFT` or `STALE_VERSION`), never silently applied to a published template. Test: Task 5 `editAfterPublish_409`.

---

## File Structure

```
backend/src/main/resources/db/migration/V3__kpi_templates.sql
backend/src/main/java/com/kpi365/kpi/
  FieldType.java, Unit.java, Direction.java, TemplateStatus.java
  scoring/Bands.java              four thresholds + defaults + validation
  scoring/FieldDef.java           record: what the engine needs to score one field
  scoring/FieldInput.java         record: rating | yes/no | actual+target
  scoring/ScoreCalculator.java    pure: fieldScore, finalScore
  scoring/ScoringException.java   input problems the engine reports (→ 400)
  KpiTemplate.java, KpiField.java entities
  TemplateDtos.java               request/response records
  TemplateService.java            draft CRUD, fields, publish, versions, archive
  TemplateResolver.java           which published template applies to a user
  TemplateResource.java           /api/templates endpoints
backend/src/test/java/com/kpi365/kpi/
  scoring/ScoreCalculatorTest.java   (plain JUnit, no Quarkus)
  KpiRowLevelSecurityTest.java
  TemplateResourceTest.java          (draft CRUD + fields)
  TemplatePublishTest.java           (publish, versions, archive)
  TemplateResolverTest.java
  ScorePreviewTest.java
```

---

### Task 1: Schema and isolation for templates

**Files:**
- Create: `V3__kpi_templates.sql`, `kpi/FieldType.java`, `kpi/Unit.java`, `kpi/Direction.java`, `kpi/TemplateStatus.java`
- Modify: `support/TestData.java` (`deleteAll` truncates the new tables)
- Test: `kpi/KpiRowLevelSecurityTest.java`

**Interfaces:**
- Produces tables:
  - `kpi_template(id, company_id uuid not null fk, family_id uuid not null, version_no int not null default 1, name text not null, role_title text null, department text null, match_key text not null, status text not null default 'DRAFT', published_at timestamptz null, created_at, row_version int not null default 0)`. `match_key` = `lower(trim(coalesce(role_title,''))) || '|' || lower(trim(coalesce(department,'')))`, set by the service. Unique partial index `kpi_template_published_key_uq` on `(company_id, match_key) where status = 'PUBLISHED'`. Unique `(family_id, version_no)`. Partial unique `(family_id) where status = 'DRAFT'` (one draft per family).
  - `kpi_field(id, company_id uuid not null fk, template_id uuid not null fk on delete cascade, position int not null, name text not null, description text null, type text not null, unit text null, unit_label text null, weight int not null check (weight between 1 and 100), direction text null, band5 numeric(8,2) null, band4 numeric(8,2) null, band3 numeric(8,2) null, band2 numeric(8,2) null)`. Unique `(template_id, position)`.
- Both tables: RLS `ENABLE` + `FORCE` + `tenant_isolation` policy on `company_id`.
- Enums: `FieldType{RATING_1_5, YES_NO, NUMERIC}`, `Unit{INR, PERCENT, COUNT, HOURS, CUSTOM}`, `Direction{HIGHER_BETTER, LOWER_BETTER}`, `TemplateStatus{DRAFT, PUBLISHED, ARCHIVED}`.

- [ ] **Step 1: Write failing test `KpiRowLevelSecurityTest`** (same style as `RowLevelSecurityTest`: insert via `@DataSource("migration")`, read via the app datasource with `set_config`)
```java
@Test void tenantA_seesOnlyOwnTemplates()      // A has 1 template, B has 1 → scoped to A sees exactly A's id
@Test void tenantA_seesOnlyOwnFields()         // fields of B's template invisible when scoped to A
@Test void insertFieldForOtherTenant_rejected() // message contains "row-level security"
@Test void twoPublishedWithSameKey_rejected()  // second PUBLISHED row with same (company, match_key) → unique violation
@Test void twoDraftsInOneFamily_rejected()
```
- [ ] **Step 2: Run** `./mvnw test -Dtest=KpiRowLevelSecurityTest`. Expected: FAIL (relation "kpi_template" does not exist).
- [ ] **Step 3: Write `V3__kpi_templates.sql`** and the four enums; add `kpi_field, kpi_template` to `TestData.deleteAll()`'s truncate list.
- [ ] **Step 4: Run** `./mvnw test`. Expected: all pass (102 + 5).
- [ ] **Step 5: Commit** `git commit -m "feat: KPI template and field tables with row-level security"`

---

### Task 2: Scoring engine

**Files:**
- Create: `kpi/scoring/Bands.java`, `FieldDef.java`, `FieldInput.java`, `ScoreCalculator.java`, `ScoringException.java`
- Test: `kpi/scoring/ScoreCalculatorTest.java` (plain JUnit 5, no `@QuarkusTest`)

**Interfaces:**
- Produces:
  - `record Bands(BigDecimal min5, BigDecimal min4, BigDecimal min3, BigDecimal min2)`, `static Bands DEFAULT` = 100, 90, 75, 50, `List<String> problems()` (empty if valid: strictly decreasing, each 0–1000, none null), `int scoreFor(BigDecimal achievementPercent)`.
  - `record FieldDef(UUID id, FieldType type, int weight, Direction direction, Bands bands)`. `direction`/`bands` are null for non-numeric.
  - `record FieldInput(Integer rating, Boolean yes, BigDecimal actual, BigDecimal target)` with factories `rating(int)`, `yesNo(boolean)`, `numeric(BigDecimal actual, BigDecimal target)`.
  - `ScoringException(String code, String message)` extends `RuntimeException`; codes: `INPUT_MISSING`, `RATING_OUT_OF_RANGE`, `TARGET_NOT_POSITIVE`, `ACTUAL_NEGATIVE`.
  - `ScoreCalculator` (stateless, static): `int fieldScore(FieldDef f, FieldInput in)`, `BigDecimal achievementPercent(FieldDef f, BigDecimal actual, BigDecimal target)` (scale 4, `HALF_UP`), `BigDecimal finalScore(Map<FieldDef, Integer> fieldScores)` (Σ score×weight ÷ 100, scale 2, `HALF_UP`).
- LOWER_BETTER with actual 0 returns achievement = `Bands.MAX` (1000) so it always earns 5.

- [ ] **Step 1: Write failing tests `ScoreCalculatorTest`**
```java
@Test void rating_isTheRating()                       // rating(4) → 4
@Test void rating_outOfRange_rejected()               // rating(0), rating(6) → code RATING_OUT_OF_RANGE
@Test void yesNo_yesFiveNoOne()                       // yesNo(true) → 5, yesNo(false) → 1
@Test void numeric_higherBetter_defaultBands()        // actual/target 8.5L/10L = 85% → 3; 10L/10L → 5; 4L/10L → 1
@Test void numeric_lowerBetter_flipsRatio()           // target 10, actual 12 → 83.33% → 3; actual 9 → 111.11% → 5
@Test void numeric_lowerBetter_actualZero_isFive()    // target 5, actual 0 → 5
@Test void numeric_exactlyOnThreshold_getsHigherScore() // 90/100 → 4; 89.99/100 → 3; 50/100 → 2; 49.99/100 → 1
@Test void numeric_customBands()                      // bands 120,100,80,60: 110% → 4
@Test void numeric_zeroTarget_rejected()              // target 0 → TARGET_NOT_POSITIVE; target -1 → TARGET_NOT_POSITIVE
@Test void numeric_negativeActual_rejected()          // actual -1 → ACTUAL_NEGATIVE
@Test void missingInput_rejected()                    // numeric with null actual → INPUT_MISSING; rating type given yesNo input → INPUT_MISSING
@Test void finalScore_isWeightedAverage()             // scores 5(w50), 3(w30), 1(w20) → 3.60
@Test void finalScore_allFives_isFive()              // every field 5, weights 60+40 → 5.00 (scale 2)
@Test void bands_notDecreasing_reportsProblem()       // 100,100,75,50 → problems non-empty; DEFAULT.problems() empty
```
- [ ] **Step 2: Run** `./mvnw test -Dtest=ScoreCalculatorTest`. Expected: FAIL (classes missing).
- [ ] **Step 3: Implement** with `BigDecimal` only (no `double`). Compare with `compareTo(threshold) >= 0`.
- [ ] **Step 4: Run** `./mvnw test -Dtest=ScoreCalculatorTest`. Expected: PASS (14).
- [ ] **Step 5: Commit** `git commit -m "feat: scoring engine for rating, yes/no and numeric KPIs"`

---

### Task 3: Draft templates (create, list, get, rename, delete)

**Files:**
- Create: `kpi/KpiTemplate.java`, `kpi/KpiField.java`, `kpi/TemplateDtos.java`, `kpi/TemplateService.java`, `kpi/TemplateResource.java`
- Test: `kpi/TemplateResourceTest.java`

**Interfaces:**
- Consumes: `CurrentPrincipal`, `@TenantScoped`, `AuditService.record`, `ApiException`, `Tokens.bearer`, `TestData`.
- Produces:
  - Entities mapping Task 1's columns. `KpiTemplate` has `@Version int rowVersion` (column `row_version`) and `static String matchKey(String role, String dept)`.
  - Template JSON (`TemplateView`): `{id, familyId, versionNo, name, roleTitle, department, status, publishedAt, rowVersion, weightTotal, fields: [FieldView]}`. `FieldView`: `{id, position, name, description, type, unit, unitLabel, weight, direction, bands: {min5,min4,min3,min2} | null}`.
  - Endpoints:
    - `POST /api/templates` `{name, roleTitle?, department?}` → 201 DRAFT v1, new `familyId`.
    - `GET /api/templates?status=` → list (no fields; `weightTotal` included), ordered by `lower(name)`, then `versionNo` desc.
    - `GET /api/templates/{id}` → full view; 404 `TEMPLATE_NOT_FOUND`.
    - `PATCH /api/templates/{id}` `{name?, roleTitle?, department?, rowVersion}` → 200; key present with null clears role/department; 409 `NOT_DRAFT`, 409 `STALE_VERSION`, 400 `VALIDATION_FAILED` without `rowVersion`.
    - `DELETE /api/templates/{id}` → 204 (draft only, else 409 `NOT_DRAFT`).
  - Service methods (`TemplateService`, all `@Transactional @TenantScoped`): `TemplateView create(...)`, `List<TemplateView> list(TemplateStatus)`, `TemplateView get(UUID)`, `TemplateView update(UUID, Map<String,Object>)`, `void delete(UUID)`, plus private `KpiTemplate requireDraft(UUID)`.
  - Audit actions: `TEMPLATE_CREATED`, `TEMPLATE_UPDATED`, `TEMPLATE_DELETED`, entity type `KPI_TEMPLATE`.

- [ ] **Step 1: Write failing tests `TemplateResourceTest`** (Acme admin + Beta admin)
```java
@Test void create_returnsDraftV1()                 // 201; status DRAFT; versionNo 1; weightTotal 0; fields empty
@Test void create_blankName_400()                  // VALIDATION_FAILED
@Test void list_onlyOwnCompany()                   // Beta's template never listed for Acme
@Test void get_otherCompanyTemplate_404()
@Test void update_renamesAndClearsDepartment()      // {name:"X", department:null, rowVersion} → 200
@Test void update_staleRowVersion_409()
@Test void delete_draft_204_thenGet404()
@Test void nonAdmin_403()                          // employee bearer on POST and GET
@Test void create_writesAudit()                    // audit_event TEMPLATE_CREATED with company_id = Acme
```
- [ ] **Step 2: Run** `./mvnw test -Dtest=TemplateResourceTest`. Expected: FAIL (404s).
- [ ] **Step 3: Implement.** Reuse the Plan 1 `UserService.update` pattern for the Map-based PATCH and version check, and flush before building the response so `rowVersion` is current.
- [ ] **Step 4: Run** `./mvnw test`. Expected: all pass.
- [ ] **Step 5: Commit** `git commit -m "feat: draft KPI templates"`

---

### Task 4: Template fields

**Files:**
- Modify: `TemplateService.java`, `TemplateResource.java`, `TemplateDtos.java`
- Test: `kpi/TemplateResourceTest.java` (add)

**Interfaces:**
- Consumes: `Bands.problems()`, `Bands.DEFAULT`.
- Produces:
  - `PUT /api/templates/{id}/fields` `{rowVersion, fields: [{name, description?, type, unit?, unitLabel?, weight, direction?, bands?}]}` replaces all fields of a draft in the given order (`position` = index). Returns the template view. 409 `NOT_DRAFT`, 409 `STALE_VERSION`.
  - Validation, all errors collected into one 400 `VALIDATION_FAILED` with `details: [{index, field, message}]`:
    - name 1–120 chars; weight 1–100; at most 30 fields;
    - NUMERIC: `unit` required; `unitLabel` required iff `CUSTOM`; `direction` defaults to `HIGHER_BETTER`; `bands` default to `Bands.DEFAULT`; `bands.problems()` must be empty;
    - RATING_1_5 / YES_NO: `unit`, `unitLabel`, `direction`, `bands` must be absent.
  - Drafts may be saved with weights not summing to 100 (work in progress); `weightTotal` shows the sum.
  - Audit: `TEMPLATE_FIELDS_REPLACED` with `after = {count, weightTotal}`. Bumps the template's `rowVersion`.

- [ ] **Step 1: Write failing tests**
```java
@Test void replaceFields_savesInOrderWithDefaults()   // numeric with no bands → bands 100/90/75/50, direction HIGHER_BETTER; positions 0,1,2; weightTotal = sum
@Test void replaceFields_partialWeights_allowedOnDraft() // weights 40+30 → 200, weightTotal 70
@Test void replaceFields_numericWithoutUnit_400()     // details[0].field == "unit", index 0
@Test void replaceFields_customUnitNeedsLabel_400()
@Test void replaceFields_ratingWithBands_400()        // details[0].field == "bands"
@Test void replaceFields_badBands_400()               // bands 100,100,75,50
@Test void replaceFields_weightZero_400()
@Test void replaceFields_tooMany_400()                // 31 fields
@Test void replaceFields_reportsAllProblemsAtOnce()   // two bad fields → details size 2
@Test void replaceFields_replacesPreviousSet()        // PUT 3 then PUT 1 → 1 field
```
- [ ] **Step 2: Run.** Expected: FAIL (405/404).
- [ ] **Step 3: Implement** (delete existing fields of the template, then insert the new list).
- [ ] **Step 4: Run** `./mvnw test`. Expected: all pass.
- [ ] **Step 5: Commit** `git commit -m "feat: KPI template fields with validation"`

---

### Task 5: Publish, new version, archive

**Files:**
- Modify: `TemplateService.java`, `TemplateResource.java`
- Test: `kpi/TemplatePublishTest.java`

**Interfaces:**
- Produces:
  - `POST /api/templates/{id}/publish` `{rowVersion}`. The draft must have ≥1 field and `weightTotal == 100`, else 400 `NOT_PUBLISHABLE` with `details` (`"weights add up to 70, need 100"`, `"add at least one field"`). It sets `status=PUBLISHED`, `publishedAt=now`. Any other PUBLISHED version of the **same family** becomes ARCHIVED in the same transaction. If a PUBLISHED template of a **different** family has the same `matchKey` → 409 `TEMPLATE_KEY_CONFLICT` naming that template. Catch the unique-index race too (map constraint `kpi_template_published_key_uq` to the same 409 in `ApiExceptionMapper.persistence`).
  - `POST /api/templates/{id}/new-version` (template must be PUBLISHED) → 201 DRAFT copy with `versionNo + 1`, same `familyId`, name/role/department and all fields copied. 409 `DRAFT_EXISTS` if the family already has a draft.
  - `POST /api/templates/{id}/archive` (PUBLISHED only, else 409 `NOT_PUBLISHED`) → 204.
  - Audit: `TEMPLATE_PUBLISHED`, `TEMPLATE_VERSION_CREATED`, `TEMPLATE_ARCHIVED`.

- [ ] **Step 1: Write failing tests `TemplatePublishTest`**
```java
@Test void publish_validDraft_200()                  // status PUBLISHED, publishedAt set
@Test void publish_weightsNot100_400()               // NOT_PUBLISHABLE, details mention 70
@Test void publish_noFields_400()
@Test void publishedTemplate_isReadOnly()            // PATCH, PUT fields, DELETE → 409 NOT_DRAFT
@Test void editAfterPublish_409()                    // read draft rowVersion, publish, then PUT fields with old rowVersion → 409 (NOT_DRAFT)
@Test void newVersion_copiesFieldsAsDraftV2()        // same familyId, versionNo 2, same fields, status DRAFT
@Test void newVersion_twice_409()                    // DRAFT_EXISTS
@Test void publishV2_archivesV1()                    // v1 ARCHIVED, v2 PUBLISHED
@Test void publish_sameKeyOtherFamily_409()          // two families both role "Sales Executive" → second publish TEMPLATE_KEY_CONFLICT
@Test void publish_sameKeyDifferentCase_409()        // "Sales Executive " vs "sales executive" → TEMPLATE_KEY_CONFLICT
@Test void archive_publishedOnly()                   // archive draft → 409 NOT_PUBLISHED; archive published → 204
```
- [ ] **Step 2: Run** `./mvnw test -Dtest=TemplatePublishTest`. Expected: FAIL.
- [ ] **Step 3: Implement.** Archive the old family version before publishing the new one, so the partial unique index never sees two PUBLISHED rows for one key.
- [ ] **Step 4: Run** `./mvnw test`. Expected: all pass.
- [ ] **Step 5: Commit** `git commit -m "feat: publish, version and archive KPI templates"`

---

### Task 6: Which template applies to whom

**Files:**
- Create: `kpi/TemplateResolver.java`
- Modify: `TemplateResource.java`, `TemplateDtos.java`
- Test: `kpi/TemplateResolverTest.java`

**Interfaces:**
- Consumes: `AppUser` (Plan 1), `KpiTemplate.matchKey`.
- Produces:
  - `TemplateResolver.resolve(String roleTitle, String department) -> Optional<KpiTemplate>` (`@Transactional(MANDATORY)`, caller is tenant-scoped). It tries, in order, PUBLISHED templates with keys `role|dept`, `role|`, `|dept`, `|`, and the first hit wins. Plan 3 calls this when a cycle opens.
  - `GET /api/templates/coverage` → `[{userId, name, roleTitle, department, templateId, templateName}]` for every non-DEACTIVATED user in the company, ordered by name; `templateId` null when nothing matches. Plan 3 reuses it for the "no matching template" list.

- [ ] **Step 1: Write failing tests `TemplateResolverTest`** (publish templates through the API, then call coverage)
```java
@Test void resolve_mostSpecificWins()        // templates: role+dept, role-only, dept-only, default; user with both → role+dept one
@Test void resolve_fallsBackInOrder()        // remove role+dept → role-only; remove role-only → dept-only; remove that → default
@Test void resolve_noMatch_nullTemplate()    // no default, user with unmatched role → templateId null
@Test void resolve_ignoresDraftsAndArchived()
@Test void resolve_caseAndSpaceInsensitive() // template role "Sales Executive", user role " sales executive " → match
@Test void coverage_excludesDeactivated_andOtherCompanies()
```
- [ ] **Step 2: Run.** Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `./mvnw test`. Expected: all pass.
- [ ] **Step 5: Commit** `git commit -m "feat: resolve which KPI template applies to each employee"`

---

### Task 7: Score preview

**Files:**
- Modify: `TemplateService.java`, `TemplateResource.java`, `TemplateDtos.java`, `common/ApiExceptionMapper.java`
- Test: `kpi/ScorePreviewTest.java`

**Interfaces:**
- Consumes: `ScoreCalculator`, `FieldDef`, `FieldInput`, `ScoringException`.
- Produces:
  - `KpiField.toDef() -> FieldDef`. Plan 3 uses this to score real reviews.
  - `POST /api/templates/{id}/preview-score` `{inputs: {<fieldId>: {rating?|yes?|actual?,target?}}}`, for any status, so Admins can test bands before publishing. Returns `{fields: [{fieldId, name, achievementPercent|null, score}], finalScore}`. Every field must have an input; if any are missing, return 400 `INPUT_MISSING` listing their names. Needs `weightTotal == 100`, else 400 `NOT_PUBLISHABLE`.
  - `ApiExceptionMapper` maps `ScoringException` → 400 with its code and `details: [{fieldId}]` when known.

- [ ] **Step 1: Write failing tests `ScorePreviewTest`**
```java
@Test void preview_mixedTemplate()       // revenue NUMERIC w50 (8.5 vs 10 → 3), teamwork RATING w30 (4), training YES_NO w20 (yes → 5) → finalScore 3.70
@Test void preview_lowerBetterZero()     // complaints LOWER_BETTER target 5 actual 0 → score 5
@Test void preview_zeroTarget_400()      // code TARGET_NOT_POSITIVE, details[0].fieldId set
@Test void preview_missingInput_400()    // INPUT_MISSING, message names the field
@Test void preview_otherCompany_404()
```
- [ ] **Step 2: Run.** Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `./mvnw verify`. Expected: BUILD SUCCESS, all tests pass.
- [ ] **Step 5: Commit** `git commit -m "feat: score preview for KPI templates"`, then tick Plan 2 in the roadmap and `git commit -am "docs: mark plan 2 done"`.

---

## Done when

`cd backend && ./mvnw verify` passes. An Admin can build a template with rating, yes/no and numeric fields, publish it only when weights total 100, version it without touching past versions, see who it applies to, and preview scores. Every template table is isolated per company by RLS.
