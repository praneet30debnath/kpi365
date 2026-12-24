-- Application role: never superuser, never bypasses RLS.
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'kpi365_app') THEN
    CREATE ROLE kpi365_app LOGIN PASSWORD '${appDbPassword}' NOSUPERUSER NOBYPASSRLS;
  END IF;
END $$;

GRANT USAGE ON SCHEMA public TO kpi365_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO kpi365_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO kpi365_app;

-- A row is visible when the transaction is scoped to its company, or the system bypass flag is on.
CREATE FUNCTION app_tenant_ok(row_company uuid) RETURNS boolean LANGUAGE sql STABLE AS $$
  SELECT coalesce(current_setting('app.bypass_rls', true) = 'on', false)
      OR coalesce(row_company = nullif(current_setting('app.company_id', true), '')::uuid, false)
$$;

ALTER TABLE company ENABLE ROW LEVEL SECURITY;
ALTER TABLE company FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON company USING (app_tenant_ok(id)) WITH CHECK (app_tenant_ok(id));

ALTER TABLE app_user ENABLE ROW LEVEL SECURITY;
ALTER TABLE app_user FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON app_user USING (app_tenant_ok(company_id)) WITH CHECK (app_tenant_ok(company_id));

ALTER TABLE audit_event ENABLE ROW LEVEL SECURITY;
ALTER TABLE audit_event FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON audit_event USING (app_tenant_ok(company_id)) WITH CHECK (app_tenant_ok(company_id));
