-- What the Case Investigator has found out about a case. It only looks, so nothing else in the database refers to this.
create table investigations (
  id           uuid primary key,
  case_id      uuid not null references cases(id) on delete cascade,
  run_id       uuid not null references runs(id) on delete cascade,   -- the checks it has looked at
  status       text not null check (status in ('QUEUED', 'RUNNING', 'DONE', 'PARTIAL', 'FAILED')),
  started_by   text not null,
  model        text,
  steps        jsonb not null default '[]',
  sources      jsonb not null default '[]',                           -- what S1, S2 and so on stand for
  report       jsonb,
  removed      int not null default 0,                                -- findings that no source supported
  ai_calls     int not null default 0,
  problem      text,                                                  -- why there is no report
  created_at   timestamptz not null default now(),
  started_at   timestamptz,
  updated_at   timestamptz not null default now(),
  finished_at  timestamptz
);
create index investigations_case on investigations (case_id, created_at desc);
-- Two people can press the button at the same moment.
create unique index investigations_one_at_a_time on investigations (case_id) where status in ('QUEUED', 'RUNNING');
