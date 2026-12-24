# KPI365 Plan 1 — Backend Foundation Implementation Plan


**Goal:** A multi-tenant Quarkus API where the platform owner onboards companies, company Admins manage employees (form + CSV), and everyone can log in, with hard tenant isolation enforced by Postgres row-level security.

**Architecture:** One Quarkus (JVM) service with a `/api` REST surface over one Postgres database. Every tenant table carries `company_id`; the app connects as a non-superuser role so RLS policies always apply, and an interceptor sets `app.company_id` (from the JWT) inside each transaction. Platform/system code paths set an explicit bypass flag instead. Emails go through a Postgres outbox drained by a scheduler.

**Tech Stack:** Java 21, Quarkus 3.x LTS (Quarkus REST + Jackson, Hibernate ORM Panache, Flyway, SmallRye JWT, Scheduler, Hibernate Validator, REST Client, SmallRye Health), PostgreSQL 16, Testcontainers, RestAssured, `at.favre.lib:bcrypt`, Apache Commons CSV.

**Spec:** `docs/specs/2026-11-27-kpi365-mvp-design.md` (roadmap: `docs/plans/2026-11-27-kpi365-roadmap.md`)

## Prerequisites (one-time, on the dev machine)

- JDK 21 at `D:/JDK/jdk-21.0.12.1_windows-x64_bin/jdk-21.0.12.1`. The system default stays Java 17. Point `JAVA_HOME` at it for builds. For manual builds, run `export JAVA_HOME="/d/JDK/jdk-21.0.12.1_windows-x64_bin/jdk-21.0.12.1"` in that terminal first. Builds always go through `./mvnw`, which uses `JAVA_HOME`. `.gitignore` already exists (Task 1 keeps it and adds to it).
- Docker Desktop running (`docker version` shows a Server section) — Testcontainers needs it.
- Run all commands from Git Bash.

## Global Constraints

- Java 21; Quarkus 3.x LTS; PostgreSQL 16 (`postgres:16-alpine` in tests/dev).
- All REST endpoints under `/api` (`quarkus.rest.path=/api`); health at `/q/health`.
- Primary keys are `uuid` with `default gen_random_uuid()`; timestamps are `timestamptz`, stored UTC.
- Emails stored and compared as `lower(trim(email))`; globally unique across all companies.
- `company_id` is taken only from the authenticated JWT (claim `cid`), never from request input.
- App datasource uses role `kpi365_app` (LOGIN, NOSUPERUSER, NOBYPASSRLS). Migrations use the superuser datasource `migration`.
- Error responses: HTTP status + JSON `{"code": "UPPER_SNAKE", "message": "...", "details": [...]?}`.
- Access JWT: RS256, 15 minutes, claims `sub` (user id), `upn` (email), `cid` (company id; absent for platform owner), `groups` (`employee`, plus `admin` if admin; or only `platform`).
- Refresh token: 32 random bytes base64url, stored as SHA-256 hex, 7 days, rotated on every use; cookie `kpi365_refresh`, `HttpOnly; Secure; SameSite=Strict; Path=/api/auth; Max-Age=604800`.
- Invite and password-reset tokens: single-use, 48 hours, stored hashed (SHA-256).
- Passwords: bcrypt cost 12, minimum length 8.
- Platform owner bootstrapped from env `KPI365_PLATFORM_OWNER_EMAIL` / `KPI365_PLATFORM_OWNER_PASSWORD`.
- Email provider: `kpi365.email.provider` = `log` (dev/test) or `resend` (prod). Links use `kpi365.app-base-url`.
- Every state change to users/companies writes an `audit_event` row.

## Review Focus

1. **Excel-saved CSV (UTF-8 BOM, CRLF line endings, trailing blank line)** → must import exactly like a clean file. Test: Task 9 `import_excelBomCrlf_succeeds`.
2. **Email typed with different case/spaces (" Asha@Acme.COM ")** → login, invite, CSV and uniqueness treat it as `asha@acme.com`. Tests: Task 4 `login_emailCaseAndWhitespaceInsensitive`, Task 8 `create_duplicateEmailDifferentCase_409`.
3. **Admin sets a manager chain that loops (A→B, then B→A) or a self-manager** → rejected with 400, nothing saved. Tests: Task 8 `update_managerCycle_400`, Task 9 `import_managerCycleInFile_422`.
4. **User of a suspended company still holding a valid refresh cookie** → refresh refused (403), not silently re-issued. Test: Task 4 `refresh_suspendedCompany_403`.
5. **Same email already used in a different company** → 409/row error, never a 500 from the unique index, never reveals which company. Tests: Task 8 `create_emailUsedInOtherCompany_409`, Task 9 `import_emailInOtherCompany_422`.

---

## File Structure

```
.gitignore
backend/
  pom.xml, mvnw, .mvn/            (generated)
  docker-compose.yml              local Postgres for quarkus:dev
  src/main/resources/
    application.properties
    dev-keys/privateKey.pem, publicKey.pem   DEV/TEST ONLY keys
    db/migration/V1__core_schema.sql
    db/migration/V2__row_level_security.sql
  src/main/java/com/kpi365/
    common/ApiException.java, ApiExceptionMapper.java, Emails.java
    security/CurrentPrincipal.java
    tenancy/TenantScoped.java, SystemScoped.java, TenantScopeInterceptor.java, SystemScopeInterceptor.java
    company/Company.java, CompanyStatus.java
    users/AppUser.java, UserStatus.java, UserService.java, UserResource.java,
          HierarchyValidator.java, UserCsvImporter.java, UserDtos.java
    auth/PasswordHasher.java, TokenService.java, RefreshToken.java, PlatformOwner.java,
         PlatformOwnerBootstrap.java, AuthService.java, AuthResource.java, MeResource.java,
         OneTimeToken.java, OneTimeTokenService.java, InviteService.java, AuthDtos.java
    email/OutboxEmail.java, EmailOutbox.java, EmailSender.java, LoggingEmailSender.java,
          ResendEmailSender.java, ResendClient.java, OutboxProcessor.java
    audit/AuditEvent.java, AuditService.java
    platform/PlatformResource.java, CompanyService.java, PlatformDtos.java
  src/test/java/com/kpi365/
    support/PostgresTestResource.java, TestData.java, RecordingEmailSender.java, Tokens.java
    HealthTest.java, RowLevelSecurityTest.java, TenantScopeTest.java,
    auth/AuthResourceTest.java, auth/InviteAndResetTest.java,
    email/OutboxProcessorTest.java, platform/PlatformResourceTest.java,
    users/UserResourceTest.java, users/UserCsvImportTest.java
```

---

### Task 1: Repository and Quarkus scaffold with test database

**Files:**
- Create: `.gitignore`, `backend/` (generated), `backend/docker-compose.yml`, `backend/src/main/resources/application.properties`
- Test: `backend/src/test/java/com/kpi365/support/PostgresTestResource.java`, `backend/src/test/java/com/kpi365/HealthTest.java`

**Interfaces:**
- Produces: `PostgresTestResource` (annotate every `@QuarkusTest` with `@QuarkusTestResource(value = PostgresTestResource.class, restrictToAnnotatedClass = false)` — declare once on `HealthTest`; it then applies globally). Named datasource `migration` (superuser) and default datasource (`kpi365_app`).

- [ ] **Step 1: Init git and scaffold**

```bash
cd /d/ReactProjects/KPI365 && git init
cd /d/ReactProjects/KPI365 && mvn io.quarkus.platform:quarkus-maven-plugin:create \
  -DprojectGroupId=com.kpi365 -DprojectArtifactId=kpi365-api -DjavaVersion=21 -DnoCode \
  -Dextensions="rest,rest-jackson,hibernate-orm-panache,jdbc-postgresql,flyway,flyway-postgresql,smallrye-jwt,smallrye-jwt-build,scheduler,hibernate-validator,rest-client-jackson,smallrye-health"
mv kpi365-api backend
```

Confirm `quarkus.platform.version` in `backend/pom.xml` is a 3.x LTS release. Add dependencies: `at.favre.lib:bcrypt:0.10.2`, `org.apache.commons:commons-csv:1.12.0`; test scope: `io.quarkus:quarkus-test-security-jwt`, `org.testcontainers:postgresql` (version managed by the Quarkus BOM). `.gitignore`: `target/`, `node_modules/`, `.idea/`, `*.iml`, `.env`.

- [ ] **Step 2: Write `application.properties`**

Keys (values exact):
```
quarkus.rest.path=/api
quarkus.datasource.db-kind=postgresql
quarkus.datasource.username=kpi365_app
quarkus.datasource.password=${KPI365_APP_DB_PASSWORD:apppass}
quarkus.datasource.jdbc.url=${KPI365_DB_URL:jdbc:postgresql://localhost:5432/kpi365}
quarkus.datasource.devservices.enabled=false
quarkus.datasource.migration.db-kind=postgresql
quarkus.datasource.migration.username=${KPI365_DB_ADMIN_USER:postgres}
quarkus.datasource.migration.password=${KPI365_DB_ADMIN_PASSWORD:postgres}
quarkus.datasource.migration.jdbc.url=${KPI365_DB_URL:jdbc:postgresql://localhost:5432/kpi365}
quarkus.datasource.migration.devservices.enabled=false
quarkus.flyway.migration.migrate-at-start=true
quarkus.flyway.migration.placeholders.appDbPassword=${KPI365_APP_DB_PASSWORD:apppass}
quarkus.hibernate-orm.database.generation=none
quarkus.hibernate-orm.database.version-check.enabled=false
```
(JWT, email and platform-owner keys are added by later tasks.)

`docker-compose.yml`: one `postgres:16-alpine` service, db `kpi365`, user/password `postgres`/`postgres`, port `5432:5432`.

- [ ] **Step 3: Write `PostgresTestResource`**

Starts one `PostgreSQLContainer("postgres:16-alpine")` (db `kpi365`, user `postgres`), and **before returning** runs via JDBC as superuser: `CREATE ROLE kpi365_app LOGIN PASSWORD 'apppass' NOSUPERUSER NOBYPASSRLS`. Returns a config map setting `quarkus.datasource.jdbc.url` and `quarkus.datasource.migration.jdbc.url` to the container URL, migration user/password to the container's, and `KPI365_APP_DB_PASSWORD=apppass`.

- [ ] **Step 4: Write failing test `HealthTest.readiness_isUp`**

```java
@QuarkusTest
@QuarkusTestResource(value = PostgresTestResource.class, restrictToAnnotatedClass = false)
class HealthTest {
  @Test void readiness_isUp() {
    given().when().get("/q/health/ready").then().statusCode(200).body("status", is("UP"));
  }
}
```

- [ ] **Step 5: Run** `cd backend && ./mvnw test -Dtest=HealthTest` — Expected: PASS once the config is right. (If Flyway complains about no migrations, add an empty `db/migration/V1__core_schema.sql`; Task 2 fills it.)

- [ ] **Step 6: Commit**

```bash
git add -A && git commit -m "chore: scaffold Quarkus API with test Postgres"
```

---

### Task 2: Core schema and row-level security

**Files:**
- Create: `backend/src/main/resources/db/migration/V1__core_schema.sql`, `V2__row_level_security.sql`
- Test: `backend/src/test/java/com/kpi365/RowLevelSecurityTest.java`

**Interfaces:**
- Produces tables (column names are used verbatim by entities in later tasks):
  - `company(id, name text not null, status text not null default 'ACTIVE', approval_levels int not null default 2 check 0..3, challenge_window_days int not null default 7 check 1..60, created_at)`
  - `app_user(id, company_id uuid not null fk, email text not null, name text not null, password_hash text null, is_admin boolean not null default false, manager_id uuid null fk app_user, role_title text null, department text null, status text not null default 'INVITED', created_at, version int not null default 0)`; unique index on `lower(email)`; index on `(company_id, manager_id)`.
  - `platform_owner(id, email text unique not null, name text not null, password_hash text not null, created_at)`
  - `refresh_token(id, subject_type text not null, subject_id uuid not null, token_hash text unique not null, expires_at, revoked_at null, created_at)`
  - `one_time_token(id, user_id uuid not null fk, purpose text not null, token_hash text unique not null, expires_at, used_at null, created_at)`
  - `email_outbox(id, to_address text, subject text, body_text text, status text not null default 'PENDING', attempts int not null default 0, last_error text null, created_at, sent_at null)`
  - `audit_event(id, company_id uuid null, actor_type text not null, actor_id uuid null, entity_type text not null, entity_id uuid not null, action text not null, before_json jsonb null, after_json jsonb null, created_at)`
- RLS on `company`, `app_user`, `audit_event`. Session settings: `app.company_id` (uuid text) and `app.bypass_rls` (`'on'`).

- [ ] **Step 1: Write failing test `RowLevelSecurityTest`**

Uses `@DataSource("migration") AgroalDataSource admin` to insert companies A, B and one user in each; then uses the default `AgroalDataSource app` with `autoCommit=false` per check:

```java
@Test void appRole_isNotSuperuser() { assertFalse(queryBool(app, "select rolsuper from pg_roles where rolname = current_user")); }
@Test void noTenantSet_seesNothing() { assertEquals(0, countUsers(app, null, false)); }
@Test void tenantA_seesOnlyA() { assertEquals(1, countUsers(app, companyA, false)); assertEquals(List.of(userA), userIds(app, companyA)); }
@Test void bypass_seesAll() { assertEquals(2, countUsers(app, null, true)); }
@Test void insertIntoOtherTenant_rejected() {
  SQLException e = assertThrows(SQLException.class, () -> insertUser(app, companyA, /*row company*/ companyB));
  assertTrue(e.getMessage().contains("row-level security"));
}
@Test void companyTable_tenantSeesOnlyOwnRow() { assertEquals(1, countCompanies(app, companyA)); }
```
Helpers set `select set_config('app.company_id', ?, true)` / `set_config('app.bypass_rls','on', true)` inside the transaction, then roll back.

- [ ] **Step 2: Run** `./mvnw test -Dtest=RowLevelSecurityTest` — Expected: FAIL (tables missing).

- [ ] **Step 3: Write `V1__core_schema.sql`** with the tables above (`create extension if not exists pgcrypto;` first).

- [ ] **Step 4: Write `V2__row_level_security.sql`**

```sql
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'kpi365_app') THEN
    CREATE ROLE kpi365_app LOGIN PASSWORD '${appDbPassword}' NOSUPERUSER NOBYPASSRLS;
  END IF;
END $$;
GRANT USAGE ON SCHEMA public TO kpi365_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO kpi365_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO kpi365_app;

CREATE FUNCTION app_tenant_ok(row_company uuid) RETURNS boolean LANGUAGE sql STABLE AS $$
  SELECT current_setting('app.bypass_rls', true) = 'on'
      OR row_company = nullif(current_setting('app.company_id', true), '')::uuid
$$;
ALTER TABLE app_user ENABLE ROW LEVEL SECURITY; ALTER TABLE app_user FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON app_user USING (app_tenant_ok(company_id)) WITH CHECK (app_tenant_ok(company_id));
-- same for audit_event (company_id) and company (id)
```
Every tenant table added in later plans gets the same three statements.

- [ ] **Step 5: Run** `./mvnw test -Dtest=RowLevelSecurityTest` — Expected: PASS (6 tests).

- [ ] **Step 6: Commit** `git commit -am "feat: core schema with row-level security"` (add new files first).

---

### Task 3: Tenant scoping, principal, errors, base entities

**Files:**
- Create: `common/ApiException.java`, `common/ApiExceptionMapper.java`, `common/Emails.java`, `security/CurrentPrincipal.java`, `tenancy/TenantScoped.java`, `tenancy/SystemScoped.java`, `tenancy/TenantScopeInterceptor.java`, `tenancy/SystemScopeInterceptor.java`, `company/Company.java`, `company/CompanyStatus.java`, `users/AppUser.java`, `users/UserStatus.java`, `auth/PasswordHasher.java`
- Test: `support/TestData.java`, `support/Tokens.java`, `TenantScopeTest.java`

**Interfaces:**
- Produces:
  - `ApiException(int status, String code, String message)` + optional `List<Object> details`; mapper renders the JSON shape from Global Constraints. Also maps `ConstraintViolationException` → 400 `VALIDATION_FAILED`.
  - `Emails.normalize(String) -> String` (trim + lowercase, `Locale.ROOT`; null-safe → null).
  - `CurrentPrincipal` (`@RequestScoped`, reads `JsonWebToken`): `Optional<UUID> userId()`, `Optional<UUID> companyId()`, `boolean isAdmin()`, `boolean isPlatform()`, `UUID requireCompanyId()` (throws `ApiException(403,"NO_TENANT",...)`).
  - `@TenantScoped` / `@SystemScoped` interceptor bindings (type or method). Interceptors run inside `@Transactional` (`@Priority(Interceptor.Priority.PLATFORM_BEFORE + 300)`) and execute `select set_config('app.company_id', :cid, true)` or `select set_config('app.bypass_rls', 'on', true)` through the injected `EntityManager`. `@TenantScoped` without an active transaction throws `IllegalStateException`.
  - Panache entities `Company` (`company` table; fields `id, name, status: CompanyStatus{ACTIVE,SUSPENDED}, approvalLevels, challengeWindowDays, createdAt`) and `AppUser` (`app_user`; fields per Task 2, `status: UserStatus{INVITED,ACTIVE,DEACTIVATED}`, `@Version version`). Extend `PanacheEntityBase`, `@Id @GeneratedValue UUID id`, enums `@Enumerated(STRING)`.
  - `PasswordHasher`: `String hash(String raw)` (bcrypt cost 12), `boolean matches(String raw, String hash)`.
  - Test `TestData` (`@ApplicationScoped`, all methods `@Transactional @SystemScoped`): `UUID company(String name)`, `UUID user(UUID companyId, String email, String passwordOrNull, boolean admin, UUID managerOrNull)` (status ACTIVE when password given, else INVITED), `void suspend(UUID companyId)`, `void deleteAll()` (runs `TRUNCATE ... CASCADE` on all tables except `platform_owner` through the `@DataSource("migration")` datasource, because `kpi365_app` has no TRUNCATE privilege; call in `@BeforeEach` of every DB test).
  - Test `Tokens`: `String bearer(UUID userId, UUID companyId, String email, boolean admin)` — signs with dev key via `Jwt.claims()`; `String platformBearer(UUID ownerId, String email)`.

- [ ] **Step 1: Write failing test `TenantScopeTest`**

Uses a test-only bean `TenantProbe` (in the test file) with `@Transactional @TenantScoped long visibleUsers() { return AppUser.count(); }`.

```java
@Test @TestSecurity(user = "a@a.com", roles = "employee") @JwtSecurity(claims = @Claim(key = "cid", value = "<companyA>"))
void tenantScoped_countsOnlyOwnCompany()  // companies A (2 users) and B (1 user) → 2
@Test @TestSecurity(user = "p@x.com", roles = "platform")
void tenantScoped_withoutCompanyClaim_throwsNoTenant()  // ApiException code NO_TENANT, status 403
@Test void emails_normalize() { assertEquals("asha@acme.com", Emails.normalize("  Asha@Acme.COM ")); }
```
`@JwtSecurity` claim values must be constants, so these tests insert companies with fixed UUIDs via `TestData.companyWithId(UUID, String)` — add that method too.

- [ ] **Step 2: Run** `./mvnw test -Dtest=TenantScopeTest` — Expected: FAIL (classes missing).
- [ ] **Step 3: Implement** the files above. Dev/test JWT config is needed for `Tokens` — add now:
```
%dev,test.mp.jwt.verify.publickey.location=dev-keys/publicKey.pem
%dev,test.smallrye.jwt.sign.key.location=dev-keys/privateKey.pem
mp.jwt.verify.issuer=kpi365
smallrye.jwt.new-token.issuer=kpi365
smallrye.jwt.new-token.lifespan=900
%prod.mp.jwt.verify.publickey=${KPI365_JWT_PUBLIC_KEY}
%prod.smallrye.jwt.sign.key=${KPI365_JWT_PRIVATE_KEY}
```
Generate dev keys: `openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out privateKey.pem && openssl rsa -pubout -in privateKey.pem -out publicKey.pem` inside `src/main/resources/dev-keys/`, and add a `README` there: "DEV/TEST ONLY — prod keys come from env".
- [ ] **Step 4: Run** `./mvnw test` — Expected: all tests so far PASS.
- [ ] **Step 5: Commit** `git add -A && git commit -m "feat: tenant scoping interceptors, principal, base entities"`

---

### Task 4: Login, refresh, logout, platform owner, /me

**Files:**
- Create: `auth/TokenService.java`, `auth/RefreshToken.java`, `auth/PlatformOwner.java`, `auth/PlatformOwnerBootstrap.java`, `auth/AuthService.java`, `auth/AuthResource.java`, `auth/MeResource.java`, `auth/AuthDtos.java`
- Modify: `application.properties`
- Test: `auth/AuthResourceTest.java`

**Interfaces:**
- Consumes: `PasswordHasher`, `Emails`, `CurrentPrincipal`, `@SystemScoped`, `@TenantScoped`, `TestData`.
- Produces:
  - `TokenService`: `String accessToken(AppUser u)`, `String platformAccessToken(PlatformOwner p)`, `String newRefreshToken(String subjectType, UUID subjectId) -> raw`, `Optional<RefreshToken> consumeRefresh(String raw)` (marks revoked; empty if unknown/expired/revoked), `void revokeAllFor(UUID subjectId)`. Subject types: `"USER"`, `"PLATFORM"`.
  - Endpoints:
    - `POST /api/auth/login` `{email, password}` → 200 `{accessToken, user: {id, name, email, companyId, isAdmin, isPlatform}}` + `Set-Cookie: kpi365_refresh=...`. Errors: 401 `INVALID_CREDENTIALS` (unknown email, wrong password, INVITED, DEACTIVATED — same message), 403 `COMPANY_SUSPENDED`.
    - `POST /api/auth/refresh` (cookie) → 200 same body + new cookie; 401 `INVALID_REFRESH`; 403 `COMPANY_SUSPENDED`; 401 if user no longer ACTIVE.
    - `POST /api/auth/logout` → 204, revokes cookie's token, clears cookie (`Max-Age=0`).
    - `GET /api/me` (authenticated) → 200 `user` object as above.
  - Login lookup order: `platform_owner` by email first, then `app_user` (both via `@SystemScoped`).
  - `PlatformOwnerBootstrap` on `StartupEvent`: if `kpi365.platform-owner.email` is set and no owner with that email exists, create it.
  - Config: `kpi365.platform-owner.email=${KPI365_PLATFORM_OWNER_EMAIL:}`, `kpi365.platform-owner.password=${KPI365_PLATFORM_OWNER_PASSWORD:}`, `%test.kpi365.platform-owner.email=owner@kpi365.test`, `%test.kpi365.platform-owner.password=owner-pass-123`. The refresh cookie is always `Secure` in every profile (browsers accept Secure cookies on `http://localhost`; RestAssured ignores the flag).

- [ ] **Step 1: Write failing tests `AuthResourceTest`** (each `@BeforeEach` resets data and creates company "Acme" with `asha@acme.com` / `password-123`):

```java
@Test void login_validUser_returnsAccessTokenAndSetsRefreshCookie()
  // 200; body accessToken not blank; user.email == "asha@acme.com"; user.isAdmin == false
  // cookie kpi365_refresh present; header Set-Cookie contains "HttpOnly", "SameSite=Strict", "Path=/api/auth"
@Test void login_wrongPassword_401()                 // code == "INVALID_CREDENTIALS"
@Test void login_unknownEmail_401_sameMessage()       // message equals wrong-password message
@Test void login_emailCaseAndWhitespaceInsensitive()  // email "  Asha@Acme.COM " → 200
@Test void login_invitedUser_401()                    // user with null password
@Test void login_deactivatedUser_401()
@Test void login_suspendedCompany_403()               // code == "COMPANY_SUSPENDED"
@Test void refresh_rotatesToken_oldTokenRejected()    // refresh with cookie1 → 200 cookie2 != cookie1; refresh with cookie1 again → 401 INVALID_REFRESH
@Test void refresh_suspendedCompany_403()             // login, then TestData.suspend, then refresh → 403 COMPANY_SUSPENDED
@Test void logout_revokesRefresh()                    // logout 204; refresh with same cookie → 401
@Test void me_returnsProfile()                        // GET /api/me with accessToken → companyId == Acme id
@Test void me_withoutToken_401()
@Test void platformOwner_login_isPlatform()           // owner@kpi365.test → user.isPlatform true, companyId null
```

- [ ] **Step 2: Run** `./mvnw test -Dtest=AuthResourceTest` — Expected: FAIL (404s).
- [ ] **Step 3: Implement** the files above. Reading a suspended company requires `@SystemScoped` (the user's tenant isn't set yet during login).
- [ ] **Step 4: Run** `./mvnw test` — Expected: all PASS.
- [ ] **Step 5: Commit** `git add -A && git commit -m "feat: login, refresh rotation, logout, platform owner bootstrap"`

---

### Task 5: Email outbox

**Files:**
- Create: `email/OutboxEmail.java`, `email/EmailOutbox.java`, `email/EmailSender.java`, `email/LoggingEmailSender.java`, `email/ResendEmailSender.java`, `email/ResendClient.java`, `email/OutboxProcessor.java`
- Modify: `application.properties`
- Test: `support/RecordingEmailSender.java`, `email/OutboxProcessorTest.java`

**Interfaces:**
- Produces:
  - `EmailOutbox.enqueue(String to, String subject, String bodyText)` — `@Transactional(TxType.MANDATORY)`: joins the caller's transaction (tenant or system scoped; `email_outbox` has no RLS), so the email is only queued if the business change commits.
  - `EmailSender { void send(String to, String subject, String bodyText) throws Exception; }`; `LoggingEmailSender` (logs; selected when `kpi365.email.provider=log`), `ResendEmailSender` (`POST https://api.resend.com/emails`, header `Authorization: Bearer ${KPI365_RESEND_API_KEY}`, JSON `{from, to:[to], subject, text}`, `from = kpi365.email.from`; selected when `resend`). Select via `@LookupIfProperty`/`@IfBuildProperty` or a producer.
  - `OutboxProcessor.processBatch(int max) -> int sent` (`@SystemScoped`, picks PENDING ordered by `created_at` with `FOR UPDATE SKIP LOCKED`, each email in its own transaction); `@Scheduled(every = "30s", concurrentExecution = SKIP)` calls `processBatch(50)`. On failure: `attempts++`, `last_error` set; when `attempts` reaches 5 → `FAILED`.
  - Config: `kpi365.email.provider=${KPI365_EMAIL_PROVIDER:log}`, `kpi365.email.from=${KPI365_EMAIL_FROM:KPI365 <no-reply@kpi365.app>}`, `kpi365.app-base-url=${KPI365_APP_BASE_URL:http://localhost:5173}`, `%test.quarkus.scheduler.enabled=false`.
  - Test `RecordingEmailSender` (`@Alternative @Priority(1) @ApplicationScoped`): `List<Sent> sentTo(String email)`, `void clear()`, `void failFor(String email)`. Later tasks call `processBatch(100)` then assert on `sentTo`.

- [ ] **Step 1: Write failing tests `OutboxProcessorTest`**
```java
@Test void enqueue_outsideTransaction_throws()           // jakarta.transaction.TransactionalException
@Test void processBatch_sendsPendingAndMarksSent()      // enqueue 2 → processBatch returns 2; both SENT, sent_at set; recorder has both
@Test void processBatch_failure_incrementsAttempts()     // failFor(x) → status PENDING, attempts 1, last_error not null
@Test void processBatch_fifthFailure_marksFailed()       // 5 runs → FAILED; 6th run sends nothing
@Test void rolledBackTransaction_queuesNothing()        // enqueue inside a tx that throws → 0 rows
```
- [ ] **Step 2: Run** `./mvnw test -Dtest=OutboxProcessorTest` — Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `./mvnw test` — Expected: all PASS.
- [ ] **Step 5: Commit** `git add -A && git commit -m "feat: transactional email outbox with Resend sender"`

---

### Task 6: Invites and password reset

**Files:**
- Create: `auth/OneTimeToken.java`, `auth/OneTimeTokenService.java`, `auth/InviteService.java`
- Modify: `auth/AuthResource.java`, `auth/AuthDtos.java`
- Test: `auth/InviteAndResetTest.java`

**Interfaces:**
- Consumes: `EmailOutbox.enqueue`, `TokenService.revokeAllFor`, `PasswordHasher`.
- Produces:
  - `OneTimeTokenService`: `String issue(UUID userId, Purpose purpose)` (`Purpose{INVITE, PASSWORD_RESET}`, TTL 48h; issuing a new token invalidates the user's unused tokens of the same purpose) → raw token; `UUID consume(String raw, Purpose purpose)` → user id, throws `ApiException(400,"INVALID_TOKEN",...)` for unknown/used/expired/wrong purpose.
  - `InviteService.sendInvite(AppUser user)` — must be called inside the caller's transaction; issues INVITE token, enqueues email subject `"You're invited to KPI365"`, body containing `${app-base-url}/accept-invite?token=<raw>`.
  - Endpoints:
    - `POST /api/auth/accept-invite` `{token, password}` → 200 login body + refresh cookie; sets password, status ACTIVE. 400 `WEAK_PASSWORD` if < 8 chars.
    - `POST /api/auth/forgot-password` `{email}` → always 204. If an ACTIVE user exists: PASSWORD_RESET email with `${app-base-url}/reset-password?token=<raw>`.
    - `POST /api/auth/reset-password` `{token, password}` → 204; updates hash; `revokeAllFor(userId)`.

- [ ] **Step 1: Write failing tests `InviteAndResetTest`**
```java
@Test void acceptInvite_setsPassword_activates_canLogin()   // TestData invited user + InviteService (via test helper tx) → email link token → accept → 200; login 200
@Test void acceptInvite_reusedToken_400()                   // code INVALID_TOKEN
@Test void acceptInvite_expiredToken_400()                  // update expires_at to past via migration datasource
@Test void acceptInvite_shortPassword_400()                 // "short" → WEAK_PASSWORD; token still usable afterwards
@Test void reissuedInvite_oldTokenInvalid()
@Test void forgotPassword_unknownEmail_204_noEmail()
@Test void forgotPassword_invitedUser_204_noEmail()
@Test void resetPassword_changesPassword_revokesRefreshTokens() // old password 401, new 200, old refresh cookie 401
@Test void resetToken_cannotAcceptInvite()                  // wrong purpose → INVALID_TOKEN
```
Extract raw tokens from `RecordingEmailSender` bodies with regex `token=([A-Za-z0-9_-]+)`.
- [ ] **Step 2: Run** — Expected: FAIL. **Step 3: Implement.** **Step 4: Run** `./mvnw test` — all PASS.
- [ ] **Step 5: Commit** `git add -A && git commit -m "feat: invites and password reset with single-use tokens"`

---

### Task 7: Platform owner — company onboarding

**Files:**
- Create: `platform/PlatformResource.java`, `platform/CompanyService.java`, `platform/PlatformDtos.java`, `audit/AuditEvent.java`, `audit/AuditService.java`
- Test: `platform/PlatformResourceTest.java`

**Interfaces:**
- Consumes: `InviteService.sendInvite`, `Emails.normalize`, `@SystemScoped`.
- Produces:
  - `AuditService.record(UUID companyIdOrNull, String actorType /*USER|PLATFORM|SYSTEM*/, UUID actorId, String entityType, UUID entityId, String action, Object before, Object after)` — serializes with Jackson into jsonb; joins the caller's transaction. Used by every later plan.
  - Endpoints (all `@RolesAllowed("platform")`, services `@SystemScoped`):
    - `POST /api/platform/companies` `{name, adminName, adminEmail}` → 201 `{id, name, status, admin: {id, email, status: "INVITED"}}`; sends invite; 409 `EMAIL_IN_USE`.
    - `GET /api/platform/companies` → `[{id, name, status, userCount, createdAt}]` ordered by name.
    - `POST /api/platform/companies/{id}/suspend` and `/reactivate` → 204; 404 `COMPANY_NOT_FOUND`. Suspend also revokes refresh tokens of the company's users.
    - `POST /api/platform/companies/{id}/admins` `{userId}` → 204; sets `is_admin` on a user of that company; 404 `USER_NOT_FOUND` if user isn't in that company.
  - Audit actions: `COMPANY_CREATED`, `COMPANY_SUSPENDED`, `COMPANY_REACTIVATED`, `ADMIN_GRANTED`.

- [ ] **Step 1: Write failing tests `PlatformResourceTest`**
```java
@Test void createCompany_createsInvitedAdmin_andSendsInvite() // 201; admin.status INVITED; recorder has 1 email to admin with "accept-invite?token="
@Test void createCompany_normalizesAdminEmail()                // " Ravi@Beta.IO " stored as "ravi@beta.io"
@Test void createCompany_duplicateAdminEmail_409()             // EMAIL_IN_USE, no company created
@Test void createCompany_blankName_400()                       // VALIDATION_FAILED
@Test void nonPlatformCaller_403()                             // company admin bearer → 403 on all four endpoints
@Test void list_returnsCompaniesWithUserCounts()
@Test void suspend_blocksLogin_reactivate_restores()
@Test void grantAdmin_userFromOtherCompany_404()
@Test void createCompany_writesAuditEvent()                    // audit_event action COMPANY_CREATED, actor_type PLATFORM
```
- [ ] **Step 2: Run** — FAIL. **Step 3: Implement.** **Step 4: Run** `./mvnw test` — all PASS.
- [ ] **Step 5: Commit** `git add -A && git commit -m "feat: platform owner company onboarding"`

---

### Task 8: Admin employee management

**Files:**
- Create: `users/UserService.java`, `users/UserResource.java`, `users/HierarchyValidator.java`, `users/UserDtos.java`
- Test: `users/UserResourceTest.java`

**Interfaces:**
- Consumes: `CurrentPrincipal`, `@TenantScoped`, `InviteService.sendInvite`, `AuditService.record`, `Emails.normalize`.
- Produces:
  - `HierarchyValidator.assertValidManager(UUID userId /*nullable for new*/, UUID managerId)` — throws 400 `MANAGER_NOT_FOUND` (not visible in the tenant or DEACTIVATED), 400 `MANAGER_IS_SELF`, 400 `MANAGER_CYCLE` (walks up the `manager_id` chain from `managerId`; cycle if it reaches `userId`; cap walk at 1000).
  - `UserService.emailInUseAnywhere(String normalizedEmail) -> boolean` (`@SystemScoped`; also true if it matches a platform owner). Reused by Task 9.
  - User JSON: `{id, name, email, isAdmin, managerId, managerName, roleTitle, department, status, directReportCount}`.
  - Endpoints (all `@RolesAllowed("admin")`, `@TenantScoped`):
    - `GET /api/users?status=ACTIVE|INVITED|DEACTIVATED` → list ordered by name.
    - `GET /api/users/{id}` → 404 `USER_NOT_FOUND` (also for other tenants' ids).
    - `POST /api/users` `{name, email, roleTitle?, department?, managerId?, isAdmin?}` → 201, status INVITED, invite sent; 409 `EMAIL_IN_USE`.
    - `PATCH /api/users/{id}` (same fields minus email; all optional; `managerId: null` clears) → 200; requires `version` in body for optimistic locking, stale → 409 `STALE_VERSION`.
    - `POST /api/users/{id}/deactivate` → 204; revokes refresh tokens; 400 `CANNOT_DEACTIVATE_SELF`.
    - `POST /api/users/{id}/resend-invite` → 204; 400 `NOT_INVITED` if not INVITED.
  - Audit actions: `USER_CREATED`, `USER_UPDATED` (before/after), `USER_DEACTIVATED`, `INVITE_RESENT`.

- [ ] **Step 1: Write failing tests `UserResourceTest`** (companies Acme and Beta; Acme admin `hr@acme.com`)
```java
@Test void create_invitesUser()                         // 201, INVITED, invite email sent
@Test void create_duplicateEmailDifferentCase_409()     // existing asha@acme.com, create "ASHA@acme.com" → EMAIL_IN_USE
@Test void create_emailUsedInOtherCompany_409()         // email exists in Beta → 409 EMAIL_IN_USE, message has no company name
@Test void list_onlyOwnCompany()                        // Beta users never appear
@Test void get_otherCompanyUser_404()
@Test void update_managerFromOtherCompany_400()         // MANAGER_NOT_FOUND
@Test void update_managerSelf_400()
@Test void update_managerCycle_400()                    // A.manager=B ok; then B.manager=A → MANAGER_CYCLE, B unchanged
@Test void update_staleVersion_409()
@Test void update_writesAuditWithBeforeAndAfter()
@Test void deactivate_self_400()
@Test void deactivate_revokesSessions()                 // user's refresh cookie → 401
@Test void nonAdmin_403()                               // employee bearer → 403
@Test void directReportCount_isCorrect()
```
- [ ] **Step 2: Run** — FAIL. **Step 3: Implement.** **Step 4: Run** `./mvnw test` — all PASS.
- [ ] **Step 5: Commit** `git add -A && git commit -m "feat: admin employee management with hierarchy validation"`

---

### Task 9: CSV employee import

**Files:**
- Create: `users/UserCsvImporter.java`
- Modify: `users/UserResource.java`
- Test: `users/UserCsvImportTest.java`, `src/test/resources/csv/*.csv`

**Interfaces:**
- Consumes: `UserService.emailInUseAnywhere`, `HierarchyValidator` logic (cycle check across the merged set of existing + file rows), `InviteService.sendInvite`, `AuditService.record`.
- Produces:
  - `POST /api/users/import` (`Content-Type: text/csv`, admin only) → 200 `{created: n}`; or 422 `{code:"CSV_INVALID", message, details:[{row, column?, message}]}` with **nothing** written. Header errors → 422 `CSV_HEADER`.
  - Header (case-insensitive, any order, extra columns ignored): `name,email,role_title,department,manager_email,is_admin`. Required: `name`, `email`. `is_admin` accepts `true/false/yes/no/1/0/` (blank = false). `manager_email` may point at an existing company user or another row in the file.
  - Rows are numbered from 2 (header = row 1). Max 2000 data rows → otherwise 422 `CSV_TOO_LARGE`.
  - Parsing: strip a leading UTF-8 BOM; accept CRLF/LF; skip fully blank lines. Insert in two passes (create users, then set managers) in one transaction; one invite email per created user.
  - Audit: one `USERS_IMPORTED` event with `after = {count, emails}`.

- [ ] **Step 1: Write failing tests `UserCsvImportTest`**
```java
@Test void import_validFile_createsUsersWithManagers()  // 3 rows, row 2's manager is row 4 → created 3; managers set; 3 invite emails
@Test void import_excelBomCrlf_succeeds()                // file bytes start with EF BB BF, CRLF endings, trailing blank line
@Test void import_managerIsExistingUser()
@Test void import_duplicateEmailInFile_422_nothingCreated() // details contains row 3 "duplicate email"
@Test void import_emailInOtherCompany_422()
@Test void import_unknownManagerEmail_422()
@Test void import_managerCycleInFile_422()
@Test void import_missingEmailColumn_422_CSV_HEADER()
@Test void import_badIsAdminValue_422()                  // "maybe" → row error column is_admin
@Test void import_tooManyRows_422()
@Test void import_nonAdmin_403()
```
- [ ] **Step 2: Run** — FAIL. **Step 3: Implement** with Commons CSV (`CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).setIgnoreEmptyLines(true).setTrim(true)`), reading from a `Reader` after BOM strip. Collect all row errors before writing anything.
- [ ] **Step 4: Run** `./mvnw verify` — Expected: BUILD SUCCESS, all tests PASS.
- [ ] **Step 5: Commit** `git add -A && git commit -m "feat: CSV employee import with all-or-nothing validation"`
- [ ] **Step 6: Tick Plan 1 in the roadmap and commit** `git commit -am "docs: mark plan 1 done"`

---

## Done when

`cd backend && ./mvnw verify` passes. A platform owner can create a company and its admin, the admin can accept the invite, log in, add or import employees, and no request authenticated for company A can read or write company B's rows (enforced by RLS and covered by tests in Tasks 2, 3, 8 and 9).
