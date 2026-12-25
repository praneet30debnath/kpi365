-- Plan 2 carry-over: value lists, and (id, company_id) keys so child rows can never point into another company
alter table kpi_template add constraint kpi_template_status_ck check (status in ('DRAFT', 'PUBLISHED', 'ARCHIVED'));
alter table kpi_field add constraint kpi_field_type_ck check (type in ('RATING_1_5', 'YES_NO', 'NUMERIC'));
alter table kpi_field add constraint kpi_field_unit_ck check (unit is null or unit in ('INR', 'PERCENT', 'COUNT', 'HOURS', 'CUSTOM'));
alter table kpi_field add constraint kpi_field_direction_ck check (direction is null or direction in ('HIGHER_BETTER', 'LOWER_BETTER'));
alter table app_user add constraint app_user_id_company_uq unique (id, company_id);
alter table kpi_template add constraint kpi_template_id_company_uq unique (id, company_id);
alter table kpi_field add constraint kpi_field_id_company_uq unique (id, company_id);
alter table kpi_field add constraint kpi_field_template_company_fk
    foreign key (template_id, company_id) references kpi_template (id, company_id) on delete cascade;

create table review_cycle (
    id                    uuid primary key default gen_random_uuid(),
    company_id            uuid not null references company(id),
    name                  text not null,
    start_date            date not null,
    end_date              date not null,
    target_lock_date      date not null,
    rating_deadline       date not null,
    status                text not null default 'DRAFT' check (status in ('DRAFT', 'OPEN', 'CLOSED')),
    approval_levels       int,
    challenge_window_days int,
    opened_at             timestamptz,
    closed_at             timestamptz,
    created_at            timestamptz not null default now(),
    row_version           int not null default 0,
    check (start_date <= end_date),
    unique (id, company_id)
);
create unique index review_cycle_one_open_uq on review_cycle (company_id) where status = 'OPEN';

create table review (
    id                      uuid primary key default gen_random_uuid(),
    company_id              uuid not null references company(id),
    cycle_id                uuid not null,
    employee_id             uuid not null,
    rater_id                uuid,
    template_id             uuid,
    state                   text not null default 'DRAFT'
        check (state in ('DRAFT', 'IN_APPROVAL', 'RATED', 'DISPUTED', 'FINAL', 'CANCELLED')),
    round                   int not null default 1,
    targets_acknowledged_at timestamptz,
    rated_at                timestamptz,
    challenge_deadline      timestamptz,
    finalized_at            timestamptz,
    challenge_used          boolean not null default false,
    final_score             numeric(4,2),
    last_reminder_on        date,
    row_version             int not null default 0,
    unique (id, company_id),
    foreign key (cycle_id, company_id) references review_cycle (id, company_id),
    foreign key (employee_id, company_id) references app_user (id, company_id),
    foreign key (rater_id, company_id) references app_user (id, company_id),
    foreign key (template_id, company_id) references kpi_template (id, company_id)
);
create unique index review_cycle_employee_uq on review (cycle_id, employee_id);
create index review_rater_idx on review (rater_id);
create index review_state_idx on review (company_id, state);

create table review_item (
    id         uuid primary key default gen_random_uuid(),
    company_id uuid not null references company(id),
    review_id  uuid not null,
    field_id   uuid not null,
    target     numeric,
    actual     numeric,
    rating     int check (rating between 1 and 5),
    yes_no     boolean,
    score      int check (score between 1 and 5),
    comment    text,
    unique (review_id, field_id),
    foreign key (review_id, company_id) references review (id, company_id) on delete cascade,
    foreign key (field_id, company_id) references kpi_field (id, company_id)
);

create table approval_step (
    id          uuid primary key default gen_random_uuid(),
    company_id  uuid not null references company(id),
    review_id   uuid not null,
    round       int not null,
    seq         int not null,
    approver_id uuid not null,
    decision    text not null default 'PENDING' check (decision in ('PENDING', 'APPROVED', 'SENT_BACK', 'SKIPPED')),
    comment     text,
    decided_at  timestamptz,
    unique (review_id, round, seq),
    foreign key (review_id, company_id) references review (id, company_id) on delete cascade,
    foreign key (approver_id, company_id) references app_user (id, company_id)
);
create index approval_step_approver_idx on approval_step (approver_id, decision);

create table dispute (
    id                 uuid primary key default gen_random_uuid(),
    company_id         uuid not null references company(id),
    review_id          uuid not null,
    round              int not null,
    reason             text not null,
    skip_level_id      uuid,
    skip_level_comment text,
    decided_by         uuid,
    outcome            text check (outcome in ('UPHELD', 'REVISED')),
    resolution_comment text,
    created_at         timestamptz not null default now(),
    decided_at         timestamptz,
    unique (review_id, round),
    foreign key (review_id, company_id) references review (id, company_id) on delete cascade,
    foreign key (skip_level_id, company_id) references app_user (id, company_id),
    foreign key (decided_by, company_id) references app_user (id, company_id)
);

ALTER TABLE review_cycle ENABLE ROW LEVEL SECURITY;
ALTER TABLE review_cycle FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON review_cycle USING (app_tenant_ok(company_id)) WITH CHECK (app_tenant_ok(company_id));

ALTER TABLE review ENABLE ROW LEVEL SECURITY;
ALTER TABLE review FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON review USING (app_tenant_ok(company_id)) WITH CHECK (app_tenant_ok(company_id));

ALTER TABLE review_item ENABLE ROW LEVEL SECURITY;
ALTER TABLE review_item FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON review_item USING (app_tenant_ok(company_id)) WITH CHECK (app_tenant_ok(company_id));

ALTER TABLE approval_step ENABLE ROW LEVEL SECURITY;
ALTER TABLE approval_step FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON approval_step USING (app_tenant_ok(company_id)) WITH CHECK (app_tenant_ok(company_id));

ALTER TABLE dispute ENABLE ROW LEVEL SECURITY;
ALTER TABLE dispute FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON dispute USING (app_tenant_ok(company_id)) WITH CHECK (app_tenant_ok(company_id));
