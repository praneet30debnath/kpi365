create table kpi_template (
    id           uuid primary key default gen_random_uuid(),
    company_id   uuid not null references company(id),
    family_id    uuid not null,
    version_no   int  not null default 1,
    name         text not null,
    role_title   text,
    department   text,
    -- lower(trim(role)) || '|' || lower(trim(department)); set by the application
    match_key    text not null,
    status       text not null default 'DRAFT',
    published_at timestamptz,
    created_at   timestamptz not null default now(),
    row_version  int  not null default 0
);
create unique index kpi_template_published_key_uq on kpi_template (company_id, match_key) where status = 'PUBLISHED';
create unique index kpi_template_family_version_uq on kpi_template (family_id, version_no);
create unique index kpi_template_one_draft_uq on kpi_template (family_id) where status = 'DRAFT';
create index kpi_template_company_idx on kpi_template (company_id, status);

create table kpi_field (
    id          uuid primary key default gen_random_uuid(),
    company_id  uuid not null references company(id),
    template_id uuid not null references kpi_template(id) on delete cascade,
    position    int  not null,
    name        text not null,
    description text,
    type        text not null,
    unit        text,
    unit_label  text,
    weight      int  not null check (weight between 1 and 100),
    direction   text,
    band5       numeric(8,2),
    band4       numeric(8,2),
    band3       numeric(8,2),
    band2       numeric(8,2)
);
create unique index kpi_field_position_uq on kpi_field (template_id, position);

ALTER TABLE kpi_template ENABLE ROW LEVEL SECURITY;
ALTER TABLE kpi_template FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON kpi_template USING (app_tenant_ok(company_id)) WITH CHECK (app_tenant_ok(company_id));

ALTER TABLE kpi_field ENABLE ROW LEVEL SECURITY;
ALTER TABLE kpi_field FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON kpi_field USING (app_tenant_ok(company_id)) WITH CHECK (app_tenant_ok(company_id));
