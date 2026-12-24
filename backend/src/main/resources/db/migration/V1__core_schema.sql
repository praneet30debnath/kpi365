create extension if not exists pgcrypto;

create table company (
    id                    uuid primary key default gen_random_uuid(),
    name                  text not null,
    status                text not null default 'ACTIVE',
    approval_levels       int  not null default 2 check (approval_levels between 0 and 3),
    challenge_window_days int  not null default 7 check (challenge_window_days between 1 and 60),
    created_at            timestamptz not null default now()
);

create table app_user (
    id            uuid primary key default gen_random_uuid(),
    company_id    uuid not null references company(id),
    email         text not null,
    name          text not null,
    password_hash text,
    is_admin      boolean not null default false,
    manager_id    uuid references app_user(id),
    role_title    text,
    department    text,
    status        text not null default 'INVITED',
    created_at    timestamptz not null default now(),
    version       int not null default 0
);
create unique index app_user_email_uq on app_user (lower(email));
create index app_user_company_manager_idx on app_user (company_id, manager_id);

create table platform_owner (
    id            uuid primary key default gen_random_uuid(),
    email         text not null unique,
    name          text not null,
    password_hash text not null,
    created_at    timestamptz not null default now()
);

create table refresh_token (
    id           uuid primary key default gen_random_uuid(),
    subject_type text not null,
    subject_id   uuid not null,
    token_hash   text not null unique,
    expires_at   timestamptz not null,
    revoked_at   timestamptz,
    created_at   timestamptz not null default now()
);
create index refresh_token_subject_idx on refresh_token (subject_id);

create table one_time_token (
    id         uuid primary key default gen_random_uuid(),
    user_id    uuid not null references app_user(id),
    purpose    text not null,
    token_hash text not null unique,
    expires_at timestamptz not null,
    used_at    timestamptz,
    created_at timestamptz not null default now()
);

create table email_outbox (
    id         uuid primary key default gen_random_uuid(),
    to_address text not null,
    subject    text not null,
    body_text  text not null,
    status     text not null default 'PENDING',
    attempts   int  not null default 0,
    last_error text,
    created_at timestamptz not null default now(),
    sent_at    timestamptz
);
create index email_outbox_pending_idx on email_outbox (created_at) where status = 'PENDING';

create table audit_event (
    id          uuid primary key default gen_random_uuid(),
    company_id  uuid,
    actor_type  text not null,
    actor_id    uuid,
    entity_type text not null,
    entity_id   uuid not null,
    action      text not null,
    before_json jsonb,
    after_json  jsonb,
    created_at  timestamptz not null default now()
);
create index audit_event_entity_idx on audit_event (company_id, entity_type, entity_id);
