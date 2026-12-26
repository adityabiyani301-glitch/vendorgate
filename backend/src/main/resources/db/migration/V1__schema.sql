-- Vendors we already work with. "History" for comparisons comes from here.
create table vendors (
  id              bigserial primary key,
  vendor_code     text not null unique,
  legal_name      text not null,
  trade_name      text,
  entity_type     text not null,
  pan             text not null unique,
  gstin           text not null,
  state           text not null,
  address         text,
  contact_name    text,
  email           text,
  phone           text,
  bank_name       text,
  account_holder  text,
  account_number  text not null,
  ifsc            text not null,
  onboarded_at    timestamptz not null default now(),
  source_case_id  uuid
);
create index vendors_account on vendors (account_number, ifsc);
create index vendors_gstin on vendors (gstin);

create table vendor_history (
  id          bigserial primary key,
  vendor_id   bigint not null references vendors(id),
  changed_at  timestamptz not null default now(),
  field       text not null,
  old_value   text,
  new_value   text,
  case_id     uuid,
  actor       text not null
);

-- Stand-ins for outside services (all data is made up).
create table tax_registry (
  gstin       text primary key,
  pan         text not null,
  legal_name  text not null,
  trade_name  text,
  state       text not null,
  status      text not null
);
create table bank_registry (
  ifsc            text not null,
  account_number  text not null,
  holder_name     text not null,
  bank_name       text not null,
  primary key (ifsc, account_number)
);
create table blocklist (
  id      bigserial primary key,
  kind    text not null,
  value   text not null,
  reason  text not null,
  unique (kind, value)
);

create sequence case_ref_seq;
create sequence vendor_code_seq start 2001;
create table cases (
  id              uuid primary key,
  ref             text not null unique,
  respond_token   text not null unique,
  batch_id        uuid,
  vendor_name     text,
  status          text not null,           -- PROCESSING, APPROVED, PENDING, REJECTED, FAILED
  owner           text,                    -- who acts next when PENDING: VENDOR or REVIEWER
  summary         text,
  decided_by      text,
  round           int  not null default 1,
  overrides       jsonb not null default '{}',
  deep_read       boolean not null default false,
  sample          text,
  created_at      timestamptz not null default now(),
  updated_at      timestamptz not null default now()
);
create index cases_created on cases (created_at desc);
create index cases_batch on cases (batch_id);

create table case_files (
  id           uuid primary key,
  case_id      uuid not null references cases(id),
  round        int not null,
  file_name    text not null,
  sha256       text not null,
  size_bytes   int not null,
  pages        int not null,
  content      bytea not null,
  uploaded_at  timestamptz not null default now()
);
create index case_files_case on case_files (case_id);
create index case_files_sha on case_files (sha256);

create table runs (
  id           uuid primary key,
  case_id      uuid not null references cases(id),
  round        int not null,
  trigger      text not null,              -- UPLOAD, RESUBMISSION, CORRECTION
  actor        text not null,
  status       text not null,              -- QUEUED, RUNNING, DONE, FAILED
  decision     text,
  owner        text,
  read_result  jsonb,
  findings     jsonb not null default '[]',
  queued_at    timestamptz not null default now(),
  started_at   timestamptz,
  finished_at  timestamptz,
  error        text
);
create index runs_case on runs (case_id, queued_at desc);
create index runs_status on runs (status);

create table run_stages (
  run_id       uuid not null references runs(id),
  idx          int not null,
  code         text not null,
  title        text not null,
  status       text not null,              -- WAITING, RUNNING, PASSED, ATTENTION, FAILED, SKIPPED
  summary      text,
  started_at   timestamptz,
  finished_at  timestamptz,
  primary key (run_id, idx)
);

create table emails (
  id          uuid primary key,
  case_id     uuid not null references cases(id),
  kind        text not null,
  to_address  text,
  subject     text not null,
  body        text not null,
  status      text not null,               -- RECORDED, SENT, FAILED
  detail      text,
  created_at  timestamptz not null default now()
);
create index emails_case on emails (case_id);

create table read_cache (
  sha256      text not null,
  model       text not null,
  result      jsonb not null,
  created_at  timestamptz not null default now(),
  primary key (sha256, model)
);
create table ai_calls (
  id         bigserial primary key,
  called_at  timestamptz not null default now(),
  model      text not null,
  ok         boolean not null,
  detail     text
);

-- The audit trail can be added to but not edited or deleted, even by the app.
create table audit_log (
  id       bigserial primary key,
  case_id  uuid,
  at       timestamptz not null default now(),
  actor    text not null,
  action   text not null,
  detail   text
);
create index audit_case on audit_log (case_id, id);

create function audit_is_append_only() returns trigger language plpgsql as $$
begin
  raise exception 'audit_log is append-only';
end $$;
create trigger audit_no_change before update or delete on audit_log
  for each row execute function audit_is_append_only();
